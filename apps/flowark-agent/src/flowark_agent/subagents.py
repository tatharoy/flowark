"""Log, trace and health subagents: narrow jobs, isolated context, one typed Finding each.

Deterministic where possible: the queries come from Flowark, code runs the reads and reduces the output, the
model only judges ok / failed / affected / unknown against the indicators and summarises.
"""

from __future__ import annotations

import json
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
from .contracts.adapter_schema import AdapterRequest, AdapterResult
from .llm import ModelError
from .reduce import reduce_rows

ROLE_PROMPTS = {
    "logs": "You judge whether ONE system handled a request, from reduced log output.",
    "trace": "You judge where a request went wrong in ONE system, from reduced trace spans.",
    "health": "You judge the health of ONE system from its open problems, monitors and dashboard panels. "
    "Flowark sets no thresholds: use only verdicts the tool gave (panel threshold, monitor, problem). "
    "Without one, report values and trend without calling them high or low.",
}
JUDGE_SCHEMA = (
    '{"status": "ok|failed|affected|unknown", "confidence": "confirmed|inferred|unknown", "reason": "string or null", '
    '"summary": "one sentence", "evidence": ["up to 5 short lines copied from the data"], '
    '"externalCalls": [{"systemId": 0, "status": "ok|failed|not_reached", "reason": "the error as this system saw it"}]}'
)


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


def _read_requests(
    ctx: RunContext, task: dict[str, Any], identifier: str | None
) -> list[tuple[AdapterRequest, dict[str, Any]]]:
    """The reads a step needs: (request, source). One query per tool, so a step stays within a few reads."""
    window = task["window"]
    system = task["systemName"]
    base = {"version": VERSION, "runId": ctx.run_id, "stepId": task["stepId"], "window": window}
    out: list[tuple[AdapterRequest, dict[str, Any]]] = []
    signal = task["signal"]
    if signal == "logs":
        seen: set[str] = set()
        for q in task.get("queries") or []:
            if q["tool"] in seen:
                continue
            seen.add(q["tool"])
            out.append(
                (
                    AdapterRequest.model_validate(
                        {**base, "operation": "search_logs", "tool": q["tool"], "query": q["query"]}
                    ),
                    {"tool": q["tool"], "kind": "query", "queryId": q["queryId"]},
                )
            )
    elif signal == "trace":
        for tool in _tools_with(ctx, "get_trace"):
            out.append(
                (
                    AdapterRequest.model_validate(
                        {
                            **base,
                            "operation": "get_trace",
                            "tool": tool,
                            "traceId": identifier,
                            "query": identifier,
                            "services": [system],
                        }
                    ),
                    {"tool": tool, "kind": "trace"},
                )
            )
            break
    else:
        for tool in _tools_with(ctx, "list_problems"):
            out.append(
                (
                    AdapterRequest.model_validate(
                        {**base, "operation": "list_problems", "tool": tool, "services": [system]}
                    ),
                    {"tool": tool, "kind": "problem"},
                )
            )
            break
        for tool in _tools_with(ctx, "service_health"):
            out.append(
                (
                    AdapterRequest.model_validate(
                        {**base, "operation": "service_health", "tool": tool, "services": [system]}
                    ),
                    {"tool": tool, "kind": "monitor"},
                )
            )
            break
    return out


def _tools_with(ctx: RunContext, operation: str) -> list[str]:
    return [c.tool for c in ctx.request.connectors if operation in {o.value for o in c.capabilities}]


async def _dashboard_reads(
    ctx: RunContext, task: dict[str, Any]
) -> tuple[list[dict[str, Any]], list[dict[str, Any]], str | None]:
    """Reads each dashboard definition, then each relevant panel's own query. Panels per dashboard are capped and
    every panel query counts as a read. Returns (panel rows, sources, last error message)."""
    rows: list[dict[str, Any]] = []
    sources: list[dict[str, Any]] = []
    error: str | None = None
    window = task["window"]
    for dash in (task.get("dashboards") or [])[:2]:
        ref = dash.get("ref")
        if not ref:
            continue
        base = {
            "version": VERSION,
            "runId": ctx.run_id,
            "stepId": task["stepId"],
            "window": window,
            "tool": dash["tool"],
        }
        definition = await ctx.hub.call(
            AdapterRequest.model_validate({**base, "operation": "get_dashboard", "dashboardRef": ref})
        )
        if definition.error:
            error = definition.error.message
            continue
        sources.append({"tool": dash["tool"], "kind": "dashboard", "queryId": ref})
        for panel in (definition.rows or [])[:3]:
            result = await ctx.hub.call(
                AdapterRequest.model_validate(
                    {
                        **base,
                        "operation": "run_panel_query",
                        "panel": panel.get("name", ""),
                        "query": panel.get("query"),
                        "variables": {"service": task["systemName"]},
                    }
                )
            )
            if result.error:
                error = result.error.message
                continue
            rows.append(
                {
                    "dashboard": dash["name"],
                    "panel": panel.get("name"),
                    "threshold": panel.get("threshold"),
                    "values": result.rows,
                }
            )
    return rows, sources, error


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

    results: list[tuple[AdapterResult, dict[str, Any]]] = []
    errors: list[Any] = []
    sources: list[dict[str, Any]] = []
    for request, source in _read_requests(ctx, task, state.get("identifier")):
        result = await ctx.hub.call(request)
        if result.error:
            errors.append(result.error)
        else:
            results.append((result, source))
            sources.append(source)
    panel_rows: list[dict[str, Any]] = []
    if step["signal"] == "health":
        panel_rows, dash_sources, dash_error = await _dashboard_reads(ctx, task)
        sources += dash_sources
        if dash_error and not panel_rows:
            errors.append(SimpleNamespace(code=SimpleNamespace(value="other"), message=dash_error))
    if not results and not panel_rows:
        if errors:
            return _error_finding(ctx, step, system, errors[0])
        return make_finding(
            ctx,
            step,
            system,
            status="not_checked",
            confidence="unknown",
            summary="No readable tool for this system; use the links.",
            check_error=("not_supported", "No readable tool"),
        )

    fail_words = list(task.get("failureIndicators") or [])
    ok_words = list(task.get("successIndicators") or [])
    blocks: list[str] = []
    for result, source in results:
        reduced = reduce_rows(result.rows or [], result.count, fail_words, ok_words, bool(result.truncated))
        summary_line = (
            f"{source['tool']} {source['kind']}: {reduced.total} matches, {reduced.failure_matches} with a failure "
            f"indicator, {reduced.success_matches} with a success indicator"
            + (" (truncated)" if reduced.truncated else "")
        )
        blocks.append(
            data_block(
                f"{source['tool']}:{source['kind']}",
                masked(summary_line + "\n" + "\n".join(reduced.lines), ctx),
            )
        )
    if panel_rows:
        blocks.append(
            data_block("dashboards", masked(json.dumps(panel_rows, ensure_ascii=False)[:3000], ctx))
        )
    for error in errors:
        blocks.append(f"Not readable: {error.message}")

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
        + f"\n\nReply with JSON: {JUDGE_SCHEMA}"
    )
    budget = TurnBudget(task["budgets"]["maxTurns"], task["budgets"]["maxTokens"])
    role = {"logs": "log", "trace": "trace", "health": "health"}[step["signal"]]
    link_ids = [q["queryId"] for q in task.get("queries") or []]
    lines_evidence = [ln for b in blocks for ln in b.splitlines()[2:-1]][:3]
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
            sources=sources,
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
            sources=sources,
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
            sources=sources,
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
        sources=sources,
        link_ids=link_ids,
        tokens=tokens,
    )
