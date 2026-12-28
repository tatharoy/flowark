"""One system, several checks (the `health_check` intent): error lines, response time, open problems and attached dashboards.

The reads are the ones the single-kind questions make (`subagents`), judged by the same rules; here each gives one `Check` and
the row's status is the worst of them. A check that could not be read is `unknown` or `not_checked`, never `ok`. Always judged
in code: no model call.
"""

from __future__ import annotations

from typing import Any

from .context import RunContext, masked
from .rules import (
    MIN_REQUESTS,
    _one_line,
    external_calls,
    judge_error_logs,
    judge_performance,
    plural,
    problem_title,
)
from .subagents import (
    Evidence,
    _collect_performance,
    _collect_problems,
    _context_of,
    _dashboards,
    _read_dashboards,
    _search_logs,
    _service_name,
    make_finding,
)

UNCHECKED_SUMMARY = "Not checked: a health check needs a dashboard for this kind of system. Attach one."

# the worst first: a check that could not be read outranks ok
WORST = ("failed", "affected", "unknown", "not_checked", "ok")
LABELS = {
    "errors": "errors",
    "response_time": "response time",
    "problems": "problems",
    "dashboard": "dashboard",
}


def _check(kind: str, status: str, value: str | None = None, note: str | None = None) -> dict[str, Any]:
    out: dict[str, Any] = {"kind": kind, "status": status}
    if value:
        out["value"] = value[:100]
    if note:
        out["note"] = note[:200]
    return out


class _Step:
    """What the checks of one system collect besides their own row."""

    def __init__(self) -> None:
        self.sources: list[dict[str, Any]] = []
        self.errors: list[Any] = []
        self.evidence: list[str] = []
        self.confidence: dict[str, str] = {}
        self.reason: dict[str, str] = {}

    def take(self, ev: Evidence) -> None:
        self.sources += [s for s in ev.sources if s not in self.sources]
        self.errors += ev.errors


def _unread(ctx: RunContext, kind: str, ev: Evidence, why_none: str) -> dict[str, Any]:
    """A check with no usable read: not_checked (no tool, budget) or unknown (the read failed)."""
    if not ev.errors:
        return _check(kind, "not_checked", note=why_none)
    error = ev.errors[0]
    status = "not_checked" if error.code.value in ("budget_reached", "not_supported") else "unknown"
    return _check(kind, status, note=masked(error.message, ctx))


async def _errors(
    ctx: RunContext, task: dict[str, Any], state: dict[str, Any], step: _Step
) -> dict[str, Any]:
    ev = Evidence()
    if not task.get("queries"):
        return _check("errors", "not_checked", note="No log query for this system")
    await _search_logs(ctx, task, ev)
    step.take(ev)
    for call in external_calls(
        ev.rows, state.get("externals") or [], list(task.get("failureIndicators") or [])
    ):
        ctx.external_calls.setdefault(call["systemId"], []).append(
            {"caller": state["system"], **{k: call[k] for k in ("status", "reason", "evidence")}}
        )
    total = max(ev.row_total, len(ev.rows))
    if ev.rows:
        verdict = judge_error_logs(task["systemName"], ev.rows, ev.row_total)
        step.confidence["errors"] = "confirmed"
        step.reason["errors"] = verdict.summary
        step.evidence += verdict.evidence[1:]
        return _check("errors", "failed", plural(total, "error line"), masked(verdict.summary, ctx))
    if ev.errors or not ev.readable:
        return _unread(ctx, "errors", ev, "No tool can read the logs")
    return _check("errors", "ok", "0 error lines")


async def _response_time(
    ctx: RunContext, task: dict[str, Any], state: dict[str, Any], step: _Step
) -> dict[str, Any]:
    ev = await _collect_performance(ctx, task, state)
    step.take(ev)
    if not ev.readable:
        return _unread(ctx, "response_time", ev, "No tool can read response times")
    perf = ev.perf
    if perf is None or perf.requests == 0:
        return _check("response_time", "unknown", note="No requests in the window")
    verdict = judge_performance(task["systemName"], perf)
    value = f"p95 {perf.p95_ms:,.0f} ms" if perf.p95_ms is not None else plural(perf.requests, "request")
    before = (
        f"{perf.baseline_label} {perf.baseline_p95_ms:,.0f} ms" if perf.baseline_p95_ms is not None else None
    )
    note = before
    if perf.failed:
        note = f"{perf.failed:,} of {perf.requests:,} requests failed"
    elif perf.requests < MIN_REQUESTS:
        note = f"Only {perf.requests} requests; p95 not judged"
    step.confidence["response_time"] = verdict.confidence
    if verdict.status == "affected":
        step.reason["response_time"] = verdict.summary
    elif perf.baseline_p95_ms is None and (ev.errors or ctx.hub.budget_exhausted() is not None):
        # nothing to compare with because the earlier window could not be read: not a clean result
        why = ev.errors[0].message if ev.errors else "budget reached"
        return _check(
            "response_time", "unknown", value, masked(f"{perf.baseline_label} could not be read: {why}", ctx)
        )
    return _check("response_time", verdict.status, value, note)


async def _problems(
    ctx: RunContext, task: dict[str, Any], state: dict[str, Any], step: _Step
) -> dict[str, Any]:
    ev = await _collect_problems(ctx, task, state)
    step.take(ev)
    if not ev.readable:
        return _unread(ctx, "problems", ev, "No tool can read problems")
    if not ev.problem_rows:
        return _check("problems", "ok", "0 open problems")
    title = masked(problem_title(ev.problem_rows[0]), ctx)
    head = plural(len(ev.problem_rows), "open problem")
    step.confidence["problems"] = "confirmed"
    step.reason["problems"] = f"{head}, first: {title}"
    step.evidence.append(title)
    return _check("problems", "affected", head, title)


async def _dashboard(
    ctx: RunContext,
    task: dict[str, Any],
    step: _Step,
    dashboards: list[dict[str, str]],
    service: str,
    problem_open: list[dict[str, Any]],
) -> dict[str, Any]:
    if not dashboards:
        return _check("dashboard", "not_applicable", note="No dashboard attached")
    ev = Evidence()
    facts = await _read_dashboards(ctx, task, ev, dashboards, service, problem_open)
    step.take(ev)
    red = [f for f in facts if f["verdict"] == "red"]
    if red:
        step.confidence["dashboard"] = red[0]["confidence"]
        line = f"{red[0]['dashboard']}: {red[0]['panel']} is {red[0]['value']}"
        step.reason["dashboard"] = line
        return _check("dashboard", "affected", plural(len(red), "panel") + " over", line)
    if ev.errors or ev.budget_cut:
        if not ev.errors:
            return _check("dashboard", "not_checked", note="Budget reached before every panel was read")
        return _unread(ctx, "dashboard", ev, "The dashboard could not be read")
    if facts and all(f["verdict"] == "ok" for f in facts):
        return _check("dashboard", "ok", plural(len(facts), "panel") + " normal")
    return _check(
        "dashboard", "unknown", plural(len(facts), "panel"), "No threshold or earlier value to judge by"
    )


def _row_status(checks: list[dict[str, Any]]) -> str:
    found = {c["status"] for c in checks}
    return next((s for s in WORST if s in found), "not_applicable")


def _summary(name: str, checks: list[dict[str, Any]]) -> str:
    parts = []
    for c in sorted(checks, key=lambda c: WORST.index(c["status"]) if c["status"] in WORST else len(WORST)):
        if c["status"] in ("unknown", "not_checked"):
            parts.append(
                f"{LABELS[c['kind']]} {'not checked' if c['status'] == 'not_checked' else 'unknown'}"
            )
        elif c.get("value") and c["status"] != "not_applicable":
            parts.append(c["value"])
    return _one_line(f"{name}: {'; '.join(parts) or 'nothing to check'}")


async def health_step(
    ctx: RunContext,
    task: dict[str, Any],
    step_: dict[str, Any],
    system: dict[str, Any],
    state: dict[str, Any],
) -> dict[str, Any]:
    """Every check of one system as one finding."""
    infra = bool(system.get("infra"))
    kinds = ["problems", "dashboard"] if infra else ["errors", "response_time", "problems", "dashboard"]
    if system.get("restricted"):
        return _finding(
            ctx, step_, system, _Step(), [_check(k, "not_checked", note="Restricted system") for k in kinds],
            summary="Restricted system: links only.", check_error=("not_allowed", "Restricted system"),
        )  # fmt: skip
    context = await _context_of(ctx, system["id"])
    service = _service_name(context, task["systemName"])
    dashboards = _dashboards(context, task)
    if infra and not dashboards:
        return make_finding(
            ctx, step_, system, status="not_applicable", confidence="unknown", summary=UNCHECKED_SUMMARY
        )
    if (why := ctx.hub.budget_exhausted()) is not None:
        label = "Time" if why == "time" else "Reads"
        return _finding(
            ctx, step_, system, _Step(), [_check(k, "not_checked", note=f"{label} budget reached") for k in kinds],
            summary=f"{label} budget reached; use the links.", check_error=("budget_reached", f"{label} budget reached"),
        )  # fmt: skip
    await ctx.emit(
        "progress",
        {"stepId": step_["id"], "state": "started", "message": f"Checking {system['name']}"},
    )
    collected = _Step()
    checks: list[dict[str, Any]] = []
    problem_rows: list[dict[str, Any]] = []
    for kind in kinds:
        if kind == "errors":
            checks.append(await _errors(ctx, task, state, collected))
        elif kind == "response_time":
            checks.append(await _response_time(ctx, task, state, collected))
        elif kind == "problems":
            checks.append(await _problems(ctx, task, state, collected))
            if checks[-1]["status"] == "affected":
                problem_rows = [{"event.name": checks[-1].get("note", "")}]
        else:
            checks.append(await _dashboard(ctx, task, collected, dashboards, service, problem_rows))
    return _finding(ctx, step_, system, collected, checks)


def _finding(
    ctx: RunContext,
    step_: dict[str, Any],
    system: dict[str, Any],
    collected: _Step,
    checks: list[dict[str, Any]],
    *,
    summary: str | None = None,
    check_error: tuple[str, str] | None = None,
) -> dict[str, Any]:
    status = _row_status(checks)
    deciding = next((c["kind"] for c in checks if c["status"] == status), None)
    if status in ("failed", "affected"):
        confidence = collected.confidence.get(str(deciding), "confirmed")
    else:
        confidence = "inferred" if status == "ok" else "unknown"
    if check_error is None and status in ("unknown", "not_checked") and collected.errors:
        check_error = (collected.errors[0].code.value, collected.errors[0].message)
    reason = collected.reason.get(str(deciding))
    finding = make_finding(
        ctx,
        step_,
        system,
        status=status,
        confidence=confidence,
        summary=masked(summary or _summary(system["name"], checks), ctx),
        reason=masked(reason, ctx) if reason else None,
        evidence=[f"{LABELS[c['kind']]}: {c.get('value') or c.get('note') or c['status']}" for c in checks]
        + collected.evidence,
        sources=collected.sources,
        check_error=check_error,
    )
    finding["checks"] = checks
    return finding
