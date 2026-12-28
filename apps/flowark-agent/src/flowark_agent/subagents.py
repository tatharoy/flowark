"""Log, trace and health subagents: narrow jobs, isolated context, one typed Finding each.

Deterministic where possible: the queries come from Flowark, code runs the reads, reduces the output and (by default,
`agent.subagents.judge: rules`) judges it in `rules.py`: no model call, no tokens, one short line per row. With
`judge: model` a small model judges ok / failed / affected / unknown against the indicators instead.

* logs: `search_logs` with Flowark's own query, as it is. Trace ids found in the rows are kept for the trace agent.
* trace: needs a trace id: the identifier itself when it is one, a trace id an earlier log read found, or one found by a log
  read of this step. Then `get_trace`, reduced to spans per service, slow and failed spans and where the request stopped.
  No trace id means `unknown` with that note, never an invented result.
* health: `service_health` and `list_problems` for the system's service, then each readable dashboard of the system
  (`get_dashboard`, then every relevant panel through `run_panel_query`). The verdict of a panel is computed in code, in
  this order: the panel's own threshold, an open problem on the service, the same window a day earlier (Inferred), else
  only the value and trend. Flowark sets no thresholds.

Every adapter call counts as a read; a reads or time budget that runs out leaves the rest `not_checked` or partial.
"""

from __future__ import annotations

import json
import re
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import timedelta
from types import SimpleNamespace
from typing import Any, Literal

from pydantic import BaseModel, Field

from .context import (
    VERSION,
    BudgetReachedError,
    RunContext,
    TurnBudget,
    data_block,
    masked,
)
from .contracts.adapter_schema import AdapterRequest
from .flowark_tools import ToolError
from .intent import NO_IDENTIFIER_INTENTS
from .llm import ModelError
from .reduce import reduce_rows, row_text
from .reduce_signals import (
    SpanSummary,
    dashboard_ref,
    extract_trace_ids,
    judge_panel,
    looks_like_trace_id,
    numeric_series,
    reduce_spans,
)
from .rules import (
    PerfRead,
    Verdict,
    _same_system,
    count_line,
    external_calls,
    is_failure,
    judge_error_logs,
    judge_health,
    judge_logs,
    judge_performance,
    judge_problems,
    judge_trace,
    judge_trace_timing,
    plural,
    slowest_span_of,
)
from .systemkind import NOT_APPLICABLE_SUMMARY

ROLE_PROMPTS = {
    "logs": "You judge whether ONE system handled a request, from reduced log output.",
    "trace": "You judge where a request went wrong in ONE system, from reduced trace spans.",
    "health": "You judge the health of ONE system from its open problems, monitors and dashboard panels. "
    "Flowark sets no thresholds: use only verdicts the tool gave (panel threshold, monitor, problem) or the verdicts "
    "computed in the data (their source says which). Without one, report values and trend without calling them "
    "high or low.",
}
JUDGE_SCHEMA = (
    '{"status": "ok|failed|affected|unknown", "confidence": "confirmed|inferred|unknown", "reason": "string or null", '
    '"summary": "one sentence", "evidence": ["up to 5 short lines copied from the data"], '
    '"externalCalls": [{"systemId": 0, "status": "ok|failed|not_reached", "reason": "the error as this system saw it"}]}'
)
SERVICE_FIELDS = ("service", "service.name", "servicename", "dt.service.name", "service_name")
MAX_DASHBOARDS = 2
MAX_PANELS = 3
NO_TRACE_ID = "No trace id was found in the logs for this identifier; use the trace link."
NO_IDENTIFIER = "No identifier: use the log links."
NO_SPANS_NOTE = "No trace spans were found for this order; response times come from the service view."


class ExternalCall(BaseModel):
    systemId: int
    status: Literal["ok", "failed", "not_reached"]
    reason: str | None = None


class JudgeOut(BaseModel):
    status: Literal["ok", "failed", "affected", "unknown"]
    confidence: Literal["confirmed", "inferred", "unknown"] = "inferred"
    reason: str | None = Field(default=None, max_length=500)
    summary: str = Field(max_length=1000)
    evidence: list[str] = Field(default_factory=list, max_length=20)
    externalCalls: list[ExternalCall] = Field(default_factory=list)


def make_finding(
    ctx: RunContext,
    step: dict[str, Any],
    system: dict[str, Any],
    *,
    status: str,
    confidence: str,
    summary: str,
    reason: str | None = None,
    evidence: list[str] | None = None,
    sources: list[dict[str, Any]] | None = None,
    link_ids: list[str] | None = None,
    check_error: tuple[str, str] | None = None,
    tokens: tuple[int, int] = (0, 0),
) -> dict[str, Any]:
    finding: dict[str, Any] = {
        "version": VERSION,
        "runId": ctx.run_id,
        "stepId": step["id"],
        "systemId": system["id"],
        "systemName": system["name"],
        "signal": step["signal"],
        "status": status,
        "confidence": confidence,
        "summary": summary[:1000],
        "evidence": [masked(e, ctx)[:1000] for e in (evidence or [])][:20],
        "sources": sources or [],
        "linkIds": link_ids or [],
        "tokens": {"input": tokens[0], "output": tokens[1]},
    }
    if reason:
        finding["reason"] = reason[:500]
    if check_error:
        finding["checkError"] = {"code": check_error[0], "message": check_error[1][:500]}
    return finding


# --- what a step collects --------------------------------------------------------------------------------------


@dataclass
class Evidence:
    """What the reads of one step gave: quoted blocks for the model, sources, errors and whether anything was readable."""

    blocks: list[str] = field(default_factory=list)
    sources: list[dict[str, Any]] = field(default_factory=list)
    errors: list[Any] = field(default_factory=list)
    readable: bool = False
    budget_cut: bool = False
    early: str | None = None  # a reason to answer `unknown` without asking the model (nothing to judge)
    # what was read, kept as data for the rules (and for the count line of every finding)
    rows: list[dict[str, Any]] = field(default_factory=list)
    row_total: int = 0
    spans: SpanSummary | None = None
    service: str = ""
    problem_count: int = 0
    open_total: int = 0
    health_rows: list[dict[str, Any]] = field(default_factory=list)
    facts: list[dict[str, Any]] = field(default_factory=list)
    problem_rows: list[dict[str, Any]] = field(
        default_factory=list
    )  # the open problems that name the service
    perf: PerfRead | None = None  # the spans summary of the service (performance intent)

    def note_error(self, error: Any) -> None:
        self.errors.append(error)
        if error.code.value == "budget_reached":
            self.budget_cut = True


def _base(ctx: RunContext, task: dict[str, Any]) -> dict[str, Any]:
    return {"version": VERSION, "runId": ctx.run_id, "stepId": task["stepId"], "window": task["window"]}


def _tools_with(ctx: RunContext, operation: str) -> list[str]:
    return [c.tool for c in ctx.request.connectors if operation in {o.value for o in c.capabilities}]


def _log_block(ctx: RunContext, task: dict[str, Any], source: dict[str, Any], result: Any) -> str:
    reduced = reduce_rows(
        result.rows or [],
        result.count,
        list(task.get("failureIndicators") or []),
        list(task.get("successIndicators") or []),
        bool(result.truncated),
    )
    summary_line = (
        f"{source['tool']} {source['kind']}: {reduced.total} matches, {reduced.failure_matches} with a failure "
        f"indicator, {reduced.success_matches} with a success indicator"
        + (" (truncated)" if reduced.truncated else "")
    )
    return data_block(
        f"{source['tool']}:{source['kind']}", masked(summary_line + "\n" + "\n".join(reduced.lines), ctx)
    )


async def _search_logs(
    ctx: RunContext, task: dict[str, Any], ev: Evidence, *, only_first: bool = False
) -> list[dict[str, Any]]:
    """One `search_logs` read per tool with a Flowark query, the query as it is. Returns the rows read."""
    rows: list[dict[str, Any]] = []
    seen: set[str] = set()
    for q in task.get("queries") or []:
        if q["tool"] in seen:
            continue
        seen.add(q["tool"])
        request = AdapterRequest.model_validate(
            {**_base(ctx, task), "operation": "search_logs", "tool": q["tool"], "query": q["query"]}
        )
        result = await ctx.hub.call(request)
        if result.error:
            ev.note_error(result.error)
            continue
        source = {"tool": q["tool"], "kind": "query", "queryId": q["queryId"]}
        ev.readable = True
        ev.sources.append(source)
        ev.blocks.append(_log_block(ctx, task, source, result))
        found = result.rows or []
        ctx.log_rows.setdefault(task["systemId"], []).extend(found)
        ev.rows += found
        ev.row_total += result.count if result.count is not None else len(found)
        rows += found
        for trace_id in extract_trace_ids(found):
            if trace_id not in ctx.trace_ids:
                ctx.trace_ids.append(trace_id)
        if only_first:
            break
    return rows


async def _collect_logs(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    source = ctx.discovery_source
    if not task.get("queries") and source and task["systemId"] in ctx.discovered:
        # an identifier with no workflow or system: the one aggregated read already gave this system's lines (no read of its own)
        rows = ctx.discovered[task["systemId"]]
        found = SimpleNamespace(rows=rows, count=len(rows), truncated=False)
        ev.readable = True
        ev.sources.append({"tool": source["tool"], "kind": "query", "queryId": source["queryId"]})
        ev.blocks.append(_log_block(ctx, task, ev.sources[0], found))
        ev.rows, ev.row_total = list(rows), len(rows)
        return ev
    await _search_logs(ctx, task, ev)
    return ev


async def _service_view(
    ctx: RunContext, task: dict[str, Any], state: dict[str, Any], *, note: bool
) -> Evidence:
    """A slowness question about an id found no usable spans: the response times come from the service view (health checks excluded)."""
    if note and NO_SPANS_NOTE not in ctx.notes:
        ctx.notes.append(NO_SPANS_NOTE)
    return await _collect_performance(ctx, task, state)


async def _collect_trace(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    slow = bool(state.get("slow"))
    tools = _tools_with(ctx, "get_trace")
    if not tools:  # nothing can read a trace: not checked, and no log read is spent on finding a trace id
        return await _service_view(ctx, task, state, note=True) if slow else ev
    identifier = str(state.get("identifier") or "")
    trace_id = identifier.strip().lower() if looks_like_trace_id(identifier) else None
    trace_id = trace_id or (ctx.trace_ids[0] if ctx.trace_ids else None)
    if (
        trace_id is None and task.get("queries") and state.get("mode") != "C"
    ):  # mode C: no identifier to search by
        probe = Evidence()  # the log read only looks for a trace id: its rows are not this step's evidence
        await _search_logs(ctx, task, probe, only_first=True)
        ev.readable, ev.budget_cut = probe.readable, probe.budget_cut
        ev.sources, ev.blocks, ev.errors = probe.sources, probe.blocks, probe.errors
        trace_id = ctx.trace_ids[0] if ctx.trace_ids else None
    if trace_id is None:
        if slow:
            return await _service_view(ctx, task, state, note=True)
        ev.early = NO_TRACE_ID
        return ev
    if trace_id in ctx.spans:  # one get_trace per trace: the systems of a slowness question share it
        rows = ctx.spans[trace_id]
    else:
        request = AdapterRequest.model_validate(
            {**_base(ctx, task), "operation": "get_trace", "tool": tools[0], "traceId": trace_id}
        )
        result = await ctx.hub.call(request)
        if result.error:
            if slow:
                return await _service_view(ctx, task, state, note=False)
            ev.note_error(result.error)
            return ev
        rows = result.rows or []
        ctx.spans[trace_id] = rows
    spans = reduce_spans(rows, task["systemName"])
    if slow and (spans.spans == 0 or not any(_same_system(s, task["systemName"]) for s in spans.services)):
        return await _service_view(ctx, task, state, note=spans.spans == 0)
    ev.spans = spans
    ev.readable = True
    ev.sources.append({"tool": tools[0], "kind": "trace", "queryId": trace_id})
    ev.blocks.append(
        data_block(
            f"{tools[0]}:trace",
            masked(
                f"trace {trace_id}: {spans.spans} spans, {spans.failed} failed\n" + "\n".join(spans.lines),
                ctx,
            ),
        )
    )
    return ev


async def read_flow(ctx: RunContext, window: dict[str, Any]) -> dict[str, Any] | None:
    """After the log reads: when they found a trace id and a tool can read traces, one `get_trace` (shared with the trace agent
    through `ctx.spans`) gives the path of the request through the systems. None when there is nothing to read or the read
    failed: the answer then simply has no flow line."""
    tools = _tools_with(ctx, "get_trace")
    if not tools or not ctx.trace_ids:
        return None
    trace_id = ctx.trace_ids[0]
    rows = ctx.spans.get(trace_id)
    if rows is None:
        if ctx.hub.budget_exhausted() is not None:
            return None
        result = await ctx.hub.call(
            AdapterRequest.model_validate(
                {
                    "version": VERSION,
                    "runId": ctx.run_id,
                    "stepId": "flow",
                    "window": window,
                    "operation": "get_trace",
                    "tool": tools[0],
                    "traceId": trace_id,
                }
            )
        )
        if result.error:
            return None
        rows = result.rows or []
        ctx.spans[trace_id] = rows
    spans = reduce_spans(rows)
    if spans.spans == 0:
        return None
    return {"spans": spans, "tool": tools[0], "traceId": trace_id}


async def _context_of(ctx: RunContext, system_id: int) -> Any:
    if system_id not in ctx.contexts:
        try:
            ctx.contexts[system_id] = await ctx.tools.get_system_context(system_id)
        except ToolError as exc:
            ctx.log.log("error", step="system_context", status=exc.code, content=exc.message)
            ctx.contexts[system_id] = None
    return ctx.contexts[system_id]


def _service_name(context: Any, fallback: str) -> str:
    for f in getattr(context, "fields", None) or []:
        if f.name.lower() in SERVICE_FIELDS and f.value:
            return str(f.value)
    return fallback


def _dashboards(context: Any, task: dict[str, Any]) -> list[dict[str, str]]:
    """The dashboards the health agent may read, each with a machine-readable ref (stored, or parsed from the URL)."""
    raw: list[dict[str, Any]] = [d.model_dump() for d in (getattr(context, "dashboards", None) or [])]
    raw = raw or list(task.get("dashboards") or [])
    out: list[dict[str, str]] = []
    for d in raw:
        ref = dashboard_ref(d.get("ref"), d.get("url"))
        if ref:
            out.append({"name": d["name"], "tool": d["tool"], "ref": ref})
    return out[:MAX_DASHBOARDS]


def _shifted(window: dict[str, Any], delta: timedelta) -> dict[str, str]:
    from datetime import datetime  # noqa: PLC0415 - only here

    def move(value: Any) -> str:
        moment = (
            value
            if isinstance(value, datetime)
            else datetime.fromisoformat(str(value).replace("Z", "+00:00"))
        )
        return (moment - delta).isoformat().replace("+00:00", "Z")

    return {"from": move(window["from"]), "to": move(window["to"])}


async def _read_dashboards(
    ctx: RunContext,
    task: dict[str, Any],
    ev: Evidence,
    dashboards: list[dict[str, str]],
    service: str,
    problem_rows: list[dict[str, Any]],
) -> list[dict[str, Any]]:
    """The verdict of each relevant panel of each readable dashboard, computed in code."""
    base = _base(ctx, task)
    facts: list[dict[str, Any]] = []
    for dash in dashboards:
        if ev.budget_cut:
            break
        definition = await ctx.hub.call(
            AdapterRequest.model_validate(
                {**base, "operation": "get_dashboard", "tool": dash["tool"], "dashboardRef": dash["ref"]}
            )
        )
        if definition.error:
            ev.note_error(definition.error)
            continue
        ev.sources.append({"tool": dash["tool"], "kind": "dashboard", "queryId": dash["ref"]})
        for panel in (definition.rows or [])[:MAX_PANELS]:
            name = str(panel.get("panel") or panel.get("name") or "")
            if not panel.get("query"):
                continue
            if ctx.hub.budget_exhausted() is not None:
                ev.budget_cut = True
                break
            current = await ctx.hub.call(
                AdapterRequest.model_validate(
                    {
                        **base,
                        "operation": "run_panel_query",
                        "tool": dash["tool"],
                        "panel": name,
                        "query": panel["query"],
                        "variables": {"service": service},
                    }
                )
            )
            if current.error:
                ev.note_error(current.error)
                continue
            ev.readable = True
            series = numeric_series(current.rows or [])
            threshold = panel.get("threshold") if isinstance(panel.get("threshold"), (int, float)) else None
            baseline: list[float] | None = None
            if threshold is None and not problem_rows and ctx.hub.budget_exhausted() is None:
                earlier = await ctx.hub.call(
                    AdapterRequest.model_validate(
                        {
                            **{**base, "window": _shifted(task["window"], ctx.baseline or timedelta(days=1))},
                            "operation": "run_panel_query",
                            "tool": dash["tool"],
                            "panel": name,
                            "query": panel["query"],
                            "variables": {"service": service},
                        }
                    )
                )
                if earlier.error:
                    ev.note_error(earlier.error)
                else:
                    baseline = numeric_series(earlier.rows or [])
            facts.append(
                judge_panel(
                    dash["name"],
                    name,
                    series,
                    threshold=float(threshold) if threshold is not None else None,
                    problem_open=bool(problem_rows),
                    baseline=baseline,
                ).as_dict()
            )
    return facts


async def _collect_health(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    context = await _context_of(ctx, task["systemId"])
    service = _service_name(context, task["systemName"])
    ev.service = service
    base = _base(ctx, task)
    problem_rows: list[dict[str, Any]] = []

    for operation, kind in (("list_problems", "problem"), ("service_health", "monitor")):
        for tool in _tools_with(ctx, operation)[:1]:
            result = await ctx.hub.call(
                AdapterRequest.model_validate(
                    {**base, "operation": operation, "tool": tool, "services": [service]}
                )
            )
            if result.error:
                ev.note_error(result.error)
                continue
            ev.readable = True
            ev.sources.append({"tool": tool, "kind": kind})
            rows = result.rows or []
            if operation == "list_problems":
                problem_rows = [r for r in rows if service.lower() in json.dumps(r, default=str).lower()]
                ev.problem_count, ev.open_total = len(problem_rows), len(rows)
                lines = [row_text(r)[:300] for r in problem_rows[:5]]
                text = (
                    f"{len(problem_rows)} open problems mention {service} ({len(rows)} open in total)\n"
                    + "\n".join(lines)
                )
            else:
                text = f"service health of {service}\n" + "\n".join(row_text(r)[:300] for r in rows[:5])
            ev.blocks.append(data_block(f"{tool}:{kind}", masked(text, ctx)))

    facts = await _read_dashboards(ctx, task, ev, _dashboards(context, task), service, problem_rows)
    ev.facts = facts
    if facts:
        ev.blocks.append(data_block("dashboards", masked(json.dumps(facts, ensure_ascii=False)[:3000], ctx)))
    return ev


def _numeric(value: Any) -> float | None:
    if isinstance(value, bool) or value in (None, ""):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _perf_of(rows: list[dict[str, Any]], service: str) -> PerfRead | None:
    """The spans summary row of the service as milliseconds (the template's `duration` is in nanoseconds)."""
    ours = [
        r for r in rows if str(next((r[k] for k in SERVICE_FIELDS if k in r), "")).lower() == service.lower()
    ]
    picked = ours or rows
    if not picked:
        return None
    chosen = picked[0]

    def ms(key: str) -> float | None:
        raw = _numeric(chosen.get(key))
        return None if raw is None else raw / 1_000_000.0

    return PerfRead(
        requests=int(_numeric(chosen.get("requests")) or 0),
        failed=int(_numeric(chosen.get("failed")) or 0),
        p50_ms=ms("p50"),
        p95_ms=ms("p95"),
    )


async def _collect_problems(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    """Problems intent: one `list_problems` read, the open problems that name the system's service."""
    ev = Evidence()
    context = await _context_of(ctx, task["systemId"])
    service = _service_name(context, task["systemName"])
    ev.service = service
    for tool in _tools_with(ctx, "list_problems")[:1]:
        result = await ctx.hub.call(
            AdapterRequest.model_validate(
                {**_base(ctx, task), "operation": "list_problems", "tool": tool, "services": [service]}
            )
        )
        if result.error:
            ev.note_error(result.error)
            continue
        rows = result.rows or []
        ev.readable = True
        ev.sources.append({"tool": tool, "kind": "problem"})
        ev.problem_rows = [r for r in rows if service.lower() in json.dumps(r, default=str).lower()]
        ev.problem_count, ev.open_total = len(ev.problem_rows), len(rows)
        text = f"{len(ev.problem_rows)} open problems mention {service}\n" + "\n".join(
            row_text(r)[:300] for r in ev.problem_rows[:5]
        )
        ev.blocks.append(data_block(f"{tool}:problem", masked(text, ctx)))
    return ev


async def _collect_performance(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    """Performance intent: the spans summary of the service now (requests, failed, p50, p95) and the same window a day earlier."""
    ev = Evidence()
    context = await _context_of(ctx, task["systemId"])
    service = _service_name(context, task["systemName"])
    ev.service = service
    base = _base(ctx, task)
    for tool in _tools_with(ctx, "service_health")[:1]:
        result = await ctx.hub.call(
            AdapterRequest.model_validate(
                {**base, "operation": "service_health", "tool": tool, "services": [service]}
            )
        )
        if result.error:
            ev.note_error(result.error)
            continue
        ev.readable = True
        ev.sources.append({"tool": tool, "kind": "monitor"})
        ev.health_rows = result.rows or []
        perf = _perf_of(ev.health_rows, service)
        if perf is not None and perf.requests and ctx.hub.budget_exhausted() is None:
            earlier = await ctx.hub.call(
                AdapterRequest.model_validate(
                    {
                        **{**base, "window": _shifted(task["window"], ctx.baseline or timedelta(days=1))},
                        "operation": "service_health",
                        "tool": tool,
                        "services": [service],
                    }
                )
            )
            if earlier.error:
                ev.note_error(earlier.error)
            else:
                before = _perf_of(earlier.rows or [], service)
                if before is not None and before.requests:
                    perf = PerfRead(
                        perf.requests,
                        perf.failed,
                        perf.p50_ms,
                        perf.p95_ms,
                        before.p95_ms,
                        ctx.baseline_label,
                    )
        ev.perf = perf
        if perf is not None and perf.p95_ms is not None:
            ctx.p95_ms[task["systemId"]] = perf.p95_ms
        ev.blocks.append(
            data_block(f"{tool}:monitor", masked(f"service health of {service}\n{ev.perf}", ctx))
        )
    return ev


_COUNT_LINE = re.compile(r"^\d+ (log lines?|error lines?|spans?|panels?|open problems?|requests?)\b")
COLLECTORS = {"logs": _collect_logs, "trace": _collect_trace, "health": _collect_health}


def _collector_for(signal: str, system: dict[str, Any], state: dict[str, Any]) -> Any:
    """Health reads follow the question: problems and performance have their own reads (an infrastructure system keeps the dashboards)."""
    intent = state.get("intent")
    if signal == "health" and not system.get("infra"):
        if intent == "problems":
            return _collect_problems
        if intent == "performance":
            return _collect_performance
    return COLLECTORS[signal]


SIGNAL_NAMES = {"logs": "Log", "trace": "Trace", "health": "Health"}


StepRunner = Callable[
    [RunContext, dict[str, Any], dict[str, Any], dict[str, Any], dict[str, Any]], Awaitable[dict[str, Any]]
]


async def run_step(
    ctx: RunContext, state: dict[str, Any], runner: StepRunner | None = None
) -> dict[str, Any]:
    """Runs one plan step and returns {"findings": [finding], "done": [stepId]}."""
    task, step, system = state["task"], state["step"], state["system"]
    signal = str(step.get("signal") or "logs")
    with ctx.trace.span(
        "subagent",
        f"{SIGNAL_NAMES.get(signal, signal)} agent: {system['name']}",
        agent=signal,
        judge="code" if ctx.config.subagents.judge == "rules" else "model",
        input=ctx.trace.text({"system": system["name"], "signal": signal, "window": task.get("window")}),
    ) as span:
        finding = await (runner or _run_step)(ctx, task, step, system, state)
        span["output"] = ctx.trace.text(
            {
                "status": finding["status"],
                "confidence": finding.get("confidence"),
                "summary": finding.get("summary"),
                "evidence": (finding.get("evidence") or [])[:4],
            }
        )
        if finding["status"] in ("failed", "affected", "unknown"):
            span["error"] = str(finding.get("summary") or "")[:500] or None
    if not finding["linkIds"]:  # the tool links stay in every row, whatever happened
        finding["linkIds"] = [q["queryId"] for q in task.get("queries") or []]
    await ctx.emit("system_result", finding)
    first = (finding.get("evidence") or [""])[0]
    detail = first if _COUNT_LINE.match(first) else finding["status"]
    await ctx.emit(
        "progress",
        {"stepId": step["id"], "state": "finished", "message": f"{system['name']}: {detail}"[:300]},
    )
    return {"findings": [finding], "done": [step["id"]]}


def _error_finding(
    ctx: RunContext, step: dict[str, Any], system: dict[str, Any], error: Any
) -> dict[str, Any]:
    code = error.code.value
    message = error.message
    status = "not_checked" if code in ("budget_reached", "not_supported") else "unknown"
    summary = "Could not be checked automatically; use the links." if status == "not_checked" else message
    return make_finding(
        ctx, step, system, status=status, confidence="unknown", summary=summary, check_error=(code, message)
    )


async def _run_step(
    ctx: RunContext, task: dict[str, Any], step: dict[str, Any], system: dict[str, Any], state: dict[str, Any]
) -> dict[str, Any]:
    if system.get("restricted"):
        return make_finding(
            ctx,
            step,
            system,
            status="not_checked",
            confidence="unknown",
            summary="Restricted system: links only.",
            check_error=("not_allowed", "Restricted system"),
        )
    if (
        step["signal"] == "logs"
        and state.get("mode") == "C"
        and state.get("intent") not in NO_IDENTIFIER_INTENTS
    ):
        # no identifier: Flowark's per-system log queries have no identifier filter and are not searches to run. Only the links
        # (and the health reads) make sense; no read is spent and no model is asked.
        return make_finding(
            ctx, step, system, status="not_checked", confidence="unknown", summary=NO_IDENTIFIER
        )
    if system.get("infra") and step["signal"] == "health":
        # a database, broker, storage or cache is judged from its dashboards only; with none attached there is nothing to read:
        # no read is spent and it is not a problem (docs/design/ai-agents.md 4c)
        context = await _context_of(ctx, system["id"])
        if not _dashboards(context, task):
            return make_finding(
                ctx,
                step,
                system,
                status="not_applicable",
                confidence="unknown",
                summary=NOT_APPLICABLE_SUMMARY,
            )
    if (why := ctx.hub.budget_exhausted()) is not None:
        label = "Time" if why == "time" else "Reads"
        return make_finding(
            ctx,
            step,
            system,
            status="not_checked",
            confidence="unknown",
            summary=f"{label} budget reached; use the links.",
            check_error=("budget_reached", f"{label} budget reached"),
        )
    await ctx.emit(
        "progress",
        {
            "stepId": step["id"],
            "state": "started",
            "message": f"Checking {system['name']} ({step['signal']})",
        },
    )

    ev = await _collector_for(step["signal"], system, state)(ctx, task, state)
    if ev.early:
        return make_finding(
            ctx,
            step,
            system,
            status="unknown",
            confidence="unknown",
            summary=ev.early,
            sources=ev.sources,
            check_error=("not_supported", ev.early),
        )
    if not ev.readable:
        if ev.errors:
            return _error_finding(ctx, step, system, ev.errors[0])
        return make_finding(
            ctx,
            step,
            system,
            status="not_checked",
            confidence="unknown",
            summary="No readable tool for this system; use the links.",
            check_error=("not_supported", "No readable tool"),
        )

    count = _count_line_of(step["signal"], task, ev, system, state)
    if ctx.config.subagents.judge == "rules":
        finding = _judge_by_rules(ctx, task, step, system, state, ev)
    else:
        finding = await _judge_by_model(ctx, task, step, system, state, ev)
    return _with_count(finding, count)


def _count_line_of(
    signal: str, task: dict[str, Any], ev: Evidence, system: dict[str, Any], state: dict[str, Any]
) -> str | None:
    """What this step read, as the first evidence line of every finding: "3 log lines, 1 error", "9 spans, 0 failed"."""
    intent = state.get("intent")
    if signal == "logs" and intent in NO_IDENTIFIER_INTENTS:
        return plural(max(ev.row_total, len(ev.rows)), "error line")
    if signal == "health" and not system.get("infra"):
        if intent == "problems":
            return plural(ev.problem_count, "open problem")
        if intent == "performance":
            perf = ev.perf
            return f"{plural(perf.requests, 'request')}, {perf.failed} failed" if perf else "0 requests"
    if signal == "logs":
        words = list(task.get("failureIndicators") or [])
        errors = sum(1 for r in ev.rows if is_failure(r, row_text(r), words))
        return count_line(max(ev.row_total, len(ev.rows)), errors)
    if signal == "trace" and ev.spans is None and ev.perf is not None:
        return f"{plural(ev.perf.requests, 'request')}, {ev.perf.failed} failed"
    if signal == "trace" and ev.spans is not None:
        return f"{ev.spans.spans} spans, {ev.spans.failed} failed"
    if signal == "health":
        return f"{plural(len(ev.facts), 'panel')}, {plural(ev.problem_count, 'open problem')}"
    return None


def _with_count(finding: dict[str, Any], line: str | None) -> dict[str, Any]:
    if line and (not finding["evidence"] or finding["evidence"][0] != line):
        finding["evidence"] = [line, *finding["evidence"]][:20]
    return finding


def _judge_by_rules(
    ctx: RunContext,
    task: dict[str, Any],
    step: dict[str, Any],
    system: dict[str, Any],
    state: dict[str, Any],
    ev: Evidence,
) -> dict[str, Any]:
    """Judges in code: no model call, no tokens. One short line per row; the detail stays in the evidence lines."""
    signal = step["signal"]
    name = system["name"]
    fail_words = list(task.get("failureIndicators") or [])
    ok_words = list(task.get("successIndicators") or [])
    link_ids = [q["queryId"] for q in task.get("queries") or []]
    partial = (
        ("budget_reached", "The reads budget ran out before every read was made") if ev.budget_cut else None
    )
    intent = state.get("intent")
    verdict: Verdict
    if signal == "logs":
        if intent in NO_IDENTIFIER_INTENTS:
            verdict = judge_error_logs(name, ev.rows, ev.row_total)
        else:
            verdict = judge_logs(
                name, ev.rows, ev.row_total, fail_words, ok_words, list(task.get("successCodes") or [])
            )
        for call in external_calls(ev.rows, state.get("externals") or [], fail_words):
            ctx.external_calls.setdefault(call["systemId"], []).append(
                {
                    "caller": system,
                    "status": call["status"],
                    "reason": call["reason"],
                    "evidence": call["evidence"],
                }
            )
    elif (
        signal == "trace" and ev.spans is None and ev.perf is not None
    ):  # a slowness question: the service view
        verdict = judge_performance(name, ev.perf)
    elif signal == "trace":
        if ev.spans is None:
            if ev.errors:
                return _error_finding(ctx, step, system, ev.errors[0])
            verdict = Verdict(
                "unknown", "unknown", "No spans found for this trace.", evidence=["0 spans, 0 failed"]
            )
        elif state.get("slow"):
            verdict = judge_trace_timing(name, ev.spans)
            if (slowest := slowest_span_of(name, ev.spans)) is not None:
                ctx.slow[system["id"]] = (slowest[1], f"{slowest[0]} {slowest[1]:,.0f} ms")
        else:
            verdict = judge_trace(name, ev.spans)
    elif intent == "problems" and not system.get("infra"):
        verdict = judge_problems(ev.problem_rows)
    elif intent == "performance" and not system.get("infra"):
        verdict = judge_performance(name, ev.perf)
    else:
        verdict = judge_health(
            name,
            ev.service or name,
            ev.problem_count,
            ev.open_total,
            ev.health_rows,
            ev.facts,
            problems_read=any(src["kind"] == "problem" for src in ev.sources),
        )
    return make_finding(
        ctx,
        step,
        system,
        status=verdict.status,
        confidence=verdict.confidence,
        summary=masked(verdict.summary, ctx),
        reason=masked(verdict.reason, ctx) if verdict.reason else None,
        evidence=verdict.evidence,
        sources=ev.sources,
        link_ids=link_ids,
        check_error=partial,
    )


async def _judge_by_model(
    ctx: RunContext,
    task: dict[str, Any],
    step: dict[str, Any],
    system: dict[str, Any],
    state: dict[str, Any],
    ev: Evidence,
) -> dict[str, Any]:
    """The model judges the reduced evidence (`agent.subagents.judge: model`): the earlier behaviour, kept for experiments."""
    blocks = list(ev.blocks) + [f"Not readable: {e.message}" for e in ev.errors]
    fail_words = list(task.get("failureIndicators") or [])
    ok_words = list(task.get("successIndicators") or [])
    externals = state.get("externals") or []
    user = (
        f"System: {system['name']} (id {system['id']}). Signal: {step['signal']}. Window: {task['window']['from']} to {task['window']['to']}.\n"
        f"Success indicators: {ok_words or 'none given'}. Failure indicators: {fail_words or 'none given'}.\n"
        + (
            f"External systems this system calls (report only how the call looked from here, with their ids): {externals}\n"
            if externals
            else ""
        )
        + "\n".join(blocks)
        + (
            "\nNot every read was made: the reads budget ran out. Say what is missing.\n"
            if ev.budget_cut
            else ""
        )
        + f"\n\nReply with JSON: {JUDGE_SCHEMA}"
    )
    budget = TurnBudget(task["budgets"]["maxTurns"], task["budgets"]["maxTokens"])
    role = {"logs": "log", "trace": "trace", "health": "health"}[step["signal"]]
    link_ids = [q["queryId"] for q in task.get("queries") or []]
    lines_evidence = [ln for b in blocks for ln in b.splitlines()[2:-1]][:3]
    partial = (
        ("budget_reached", "The reads budget ran out before every read was made") if ev.budget_cut else None
    )
    try:
        judged = await ctx.structured(
            role=role,
            purpose=f"{role}:{system['id']}",
            system=ROLE_PROMPTS[step["signal"]],
            user=user,
            parse=JudgeOut,
            budget=budget,
        )
    except BudgetReachedError as exc:
        return make_finding(
            ctx,
            step,
            system,
            status="unknown",
            confidence="unknown",
            summary="Agent limit reached; partial evidence only.",
            evidence=lines_evidence,
            sources=ev.sources,
            link_ids=link_ids,
            check_error=("budget_reached", str(exc)),
            tokens=(budget.tokens_in, budget.tokens_out),
        )
    except ModelError as exc:
        return make_finding(
            ctx,
            step,
            system,
            status="unknown",
            confidence="unknown",
            summary="The model could not be reached.",
            sources=ev.sources,
            link_ids=link_ids,
            check_error=("unavailable", f"model: {exc}"),
        )
    tokens = (budget.tokens_in, budget.tokens_out)
    if judged is None:
        return make_finding(
            ctx,
            step,
            system,
            status="unknown",
            confidence="unknown",
            summary="The model's answer was invalid; use the links.",
            evidence=lines_evidence,
            sources=ev.sources,
            link_ids=link_ids,
            tokens=tokens,
            check_error=("invalid_model_output", "Model output failed validation twice"),
        )
    allowed = {e["id"] for e in externals}
    for call in judged.externalCalls:
        if call.systemId in allowed:
            ctx.external_calls.setdefault(call.systemId, []).append(
                {"caller": system, "status": call.status, "reason": call.reason, "evidence": judged.evidence}
            )
    return make_finding(
        ctx,
        step,
        system,
        status=judged.status,
        confidence=judged.confidence,
        summary=judged.summary,
        reason=judged.reason,
        evidence=judged.evidence,
        sources=ev.sources,
        link_ids=link_ids,
        tokens=tokens,
        check_error=partial,
    )
