"""Flow Pulse: a fixed graph, no planning. Messages flowing per workflow step, then dashboards, then an optional headline.

Red rules (design section 11): zero success messages during business hours (or a scheduled workflow's run window);
failure counts are shown as numbers. Dashboards are judged by the panel's threshold, then a monitor or alert on the
same metric, then the tool's open problems. No baseline comparison in scheduled runs. Tools without panel data are
skipped (links only).
"""

from __future__ import annotations

from datetime import datetime, time
from typing import Any
from zoneinfo import ZoneInfo

from .adapters import AdapterHub
from .config import AgentConfig
from .contracts.adapter_schema import AdapterRequest, AdapterResult
from .contracts.pulse_schema import PulseRequest, PulseResult
from .llm import ChatModel, ModelError, cost_for

VERSION = "flowark/v1"
DAYS = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"]
RANK = {"red": 3, "amber": 2, "ok": 1, "none": 0}


def _hm(value: str) -> time:
    hour, minute = value.split(":")
    return time(int(hour), int(minute))


def in_window(now: datetime, days: list[str], start: str, end: str, tz: str) -> bool:
    local = now.astimezone(ZoneInfo(tz))
    return DAYS[local.weekday()] in days and _hm(start) <= local.time() < _hm(end)


def count_of(result: AdapterResult) -> int:
    if result.count is not None and not result.rows:
        return int(result.count)
    if result.rows and "count" in result.rows[0]:
        return int(result.rows[0]["count"])
    return result.count if result.count is not None else len(result.rows or [])


def _window(request: PulseRequest) -> dict[str, str]:
    window: dict[str, str] = request.window.model_dump(mode="json", by_alias=True)
    return window


def _req(run_id: str, step: str, op: str, tool: str, window: dict[str, str], **extra: Any) -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": VERSION,
            "runId": run_id,
            "stepId": step,
            "operation": op,
            "tool": tool,
            "window": window,
            **extra,
        }
    )


async def _step(
    request: PulseRequest, hub: AdapterHub, wf_id: int, step: Any, active: bool, skipped: set[str]
) -> dict[str, Any]:
    run_id, window = request.runId.root, _window(request)
    out: dict[str, Any] = {"workflowId": wf_id, "stepId": step.stepId, "messages": 0, "failures": 0}
    if not hub.can_read(step.tool, "search_logs"):
        skipped.add(step.tool)
        return {**out, "status": "skipped"}
    counts: list[int] = []
    for query in (step.successQuery, step.failureQuery):
        result = await hub.call(_req(run_id, step.stepId, "search_logs", step.tool, window, query=query))
        if result.error:
            if result.error.code.value in ("circuit_open", "not_supported"):
                skipped.add(step.tool)
                return {**out, "status": "skipped"}
            return {
                **out,
                "status": "unknown",
                "checkError": {"code": result.error.code.value, "message": result.error.message},
            }
        counts.append(count_of(result))
    out["messages"], out["failures"] = counts
    out["status"] = "failed" if counts[0] == 0 and active else "ok"
    return out


def _verdict_from_problems(rows: list[dict[str, Any]]) -> tuple[str, str]:
    for row in rows:
        if row.get("state") in ("alert", "open", "red"):
            return "red", "monitor" if row.get("kind") == "monitor" else "problem"
    return "none", "none"


async def _dashboard(request: PulseRequest, hub: AdapterHub, item: Any, skipped: set[str]) -> dict[str, Any]:
    run_id, window = request.runId.root, _window(request)
    dash = item.dashboard
    base: dict[str, Any] = {"dashboard": dash.model_dump(mode="json", exclude_none=True), "panels": []}
    if item.systemId is not None:
        base["systemId"] = item.systemId
    if not dash.ref or not hub.can_read(dash.tool, "get_dashboard"):
        skipped.add(dash.tool)  # Kibana, the Internal Log Portal...: links only
        return {**base, "verdict": "none"}
    definition = await hub.call(
        _req(run_id, "dash", "get_dashboard", dash.tool, window, dashboardRef=dash.ref)
    )
    if definition.error:
        return {
            **base,
            "verdict": "unreadable",
            "checkError": {"code": definition.error.code.value, "message": definition.error.message},
        }
    problems: list[dict[str, Any]] | None = None
    panels: list[dict[str, Any]] = []
    for panel in (definition.rows or [])[:5]:
        res = await hub.call(
            _req(
                run_id,
                "dash",
                "run_panel_query",
                dash.tool,
                window,
                panel=panel.get("name", ""),
                query=panel.get("query"),
            )
        )
        if res.error:
            continue
        value = next(
            (float(r["value"]) for r in (res.rows or []) if isinstance(r.get("value"), (int, float))), None
        )
        verdict, source = "none", "none"
        threshold = panel.get("threshold") or {}
        if value is not None and threshold:
            if "red" in threshold and value >= threshold["red"]:
                verdict, source = "red", "panel_threshold"
            elif "amber" in threshold and value >= threshold["amber"]:
                verdict, source = "amber", "panel_threshold"
            else:
                verdict, source = "ok", "panel_threshold"
        elif hub.can_read(dash.tool, "list_problems"):
            if problems is None:
                got = await hub.call(
                    _req(run_id, "dash", "list_problems", dash.tool, window, services=[dash.name])
                )
                problems = [] if got.error else list(got.rows or [])
            verdict, source = _verdict_from_problems(problems)
        entry: dict[str, Any] = {"name": panel.get("name", ""), "verdict": verdict, "verdictSource": source}
        if value is not None:
            entry["value"] = value
        if panel.get("unit"):
            entry["unit"] = panel["unit"]
        panels.append(entry)
    overall = max((p["verdict"] for p in panels), key=lambda v: RANK[v], default="none")
    return {**base, "panels": panels, "verdict": overall}


async def run_pulse(
    request: PulseRequest,
    hub: AdapterHub,
    *,
    config: AgentConfig,
    model: ChatModel | None = None,
    now: datetime | None = None,
) -> dict[str, Any]:
    """Runs one Flow Pulse check and returns a PulseResult document."""
    now = now or datetime.now(ZoneInfo("UTC"))
    hours = request.businessHours
    business = in_window(now, [d.value for d in hours.days], hours.from_, hours.to, hours.timeZone)
    skipped: set[str] = set()
    steps: list[dict[str, Any]] = []
    for workflow in request.workflows:
        for step in workflow.steps:
            active = business
            if step.runWindow and "-" in step.runWindow:
                start, end = step.runWindow.split("-", 1)
                active = in_window(now, DAYS, start.strip(), end.strip(), hours.timeZone)
            steps.append(await _step(request, hub, workflow.workflowId, step, active, skipped))
    dashboards = [await _dashboard(request, hub, item, skipped) for item in request.dashboards]
    result: dict[str, Any] = {
        "version": VERSION,
        "runId": request.runId.root,
        "window": _window(request),
        "steps": steps,
        "dashboards": dashboards,
        "toolsSkipped": sorted(skipped),
    }
    if request.summaryModel and model is not None:
        facts = (
            f"{sum(s['status'] == 'failed' for s in steps)} of {len(steps)} workflow steps red; "
            f"{sum(d['verdict'] == 'red' for d in dashboards)} dashboards red; skipped tools: {sorted(skipped)}"
        )
        try:
            reply = await model.complete(
                model=request.summaryModel,
                purpose="pulse",
                system="Write a one-line headline "
                "for a product health check from these counts. Plain text, no advice.",
                user=facts,
            )
            cost, source = cost_for(reply, request.summaryModel, config.pricing)
            result["headline"] = reply.text.strip()[:500]
            result["usage"] = {
                "version": VERSION,
                "runId": request.runId.root,
                "total": {"input": reply.tokens_in, "output": reply.tokens_out},
                "agents": [
                    {
                        "agent": "orchestrator",
                        "model": request.summaryModel,
                        "tokens": {"input": reply.tokens_in, "output": reply.tokens_out},
                    }
                ],
                "reads": hub.reads,
                "cost": {"amount": round(cost, 6), "currency": "USD", "source": source},
            }
        except ModelError:
            pass  # without a model the page shows statuses, no summary
    return PulseResult.model_validate(result).model_dump(mode="json", by_alias=True, exclude_none=True)  # type: ignore[no-any-return]
