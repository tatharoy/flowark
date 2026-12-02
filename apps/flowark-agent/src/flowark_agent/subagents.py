"""Log, trace and health subagents: narrow jobs, isolated context, one typed Finding each.

Deterministic where possible: the queries come from Flowark, code runs the reads and reduces the output, the
model only judges ok / failed / affected / unknown against the indicators and summarises.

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
from dataclasses import dataclass, field
from datetime import timedelta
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
from .llm import ModelError
from .reduce import reduce_rows, row_text
from .reduce_signals import (
    dashboard_ref,
    extract_trace_ids,
    judge_panel,
    looks_like_trace_id,
    numeric_series,
    reduce_spans,
)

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
        rows += found
        for trace_id in extract_trace_ids(found):
            if trace_id not in ctx.trace_ids:
                ctx.trace_ids.append(trace_id)
        if only_first:
            break
    return rows


async def _collect_logs(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    await _search_logs(ctx, task, ev)
    return ev


async def _collect_trace(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    tools = _tools_with(ctx, "get_trace")
    if not tools:  # nothing can read a trace: not checked, and no log read is spent on finding a trace id
        return ev
    identifier = str(state.get("identifier") or "")
    trace_id = identifier.strip().lower() if looks_like_trace_id(identifier) else None
    trace_id = trace_id or (ctx.trace_ids[0] if ctx.trace_ids else None)
    if trace_id is None and task.get("queries"):
        await _search_logs(ctx, task, ev, only_first=True)
        trace_id = ctx.trace_ids[0] if ctx.trace_ids else None
    if trace_id is None:
        ev.early = NO_TRACE_ID
        return ev
    request = AdapterRequest.model_validate(
        {**_base(ctx, task), "operation": "get_trace", "tool": tools[0], "traceId": trace_id}
    )
    result = await ctx.hub.call(request)
    if result.error:
        ev.note_error(result.error)
        return ev
    spans = reduce_spans(result.rows or [], task["systemName"])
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


async def _collect_health(ctx: RunContext, task: dict[str, Any], state: dict[str, Any]) -> Evidence:
    ev = Evidence()
    context = await _context_of(ctx, task["systemId"])
    service = _service_name(context, task["systemName"])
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
                lines = [row_text(r)[:300] for r in problem_rows[:5]]
                text = (
                    f"{len(problem_rows)} open problems mention {service} ({len(rows)} open in total)\n"
                    + "\n".join(lines)
                )
            else:
                text = f"service health of {service}\n" + "\n".join(row_text(r)[:300] for r in rows[:5])
            ev.blocks.append(data_block(f"{tool}:{kind}", masked(text, ctx)))

    facts: list[dict[str, Any]] = []
    for dash in _dashboards(context, task):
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
                            **{**base, "window": _shifted(task["window"], timedelta(days=1))},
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
    if facts:
        ev.blocks.append(data_block("dashboards", masked(json.dumps(facts, ensure_ascii=False)[:3000], ctx)))
    return ev


COLLECTORS = {"logs": _collect_logs, "trace": _collect_trace, "health": _collect_health}


async def run_step(ctx: RunContext, state: dict[str, Any]) -> dict[str, Any]:
    """Runs one plan step and returns {"findings": [finding], "done": [stepId]}."""
    task, step, system = state["task"], state["step"], state["system"]
    finding = await _run_step(ctx, task, step, system, state)
    if not finding["linkIds"]:  # the tool links stay in every row, whatever happened
        finding["linkIds"] = [q["queryId"] for q in task.get("queries") or []]
    await ctx.emit("system_result", finding)
    await ctx.emit(
        "progress",
        {"stepId": step["id"], "state": "finished", "message": f"{system['name']}: {finding['status']}"},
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

    ev = await COLLECTORS[step["signal"]](ctx, task, state)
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
