"""The orchestrator graph (LangGraph).

scope -> focus -(clarify once)-> ask -> focus -> resolve -> plan -> [subagent x N per wave] -> join -> ... -> externals -> answer

* The orchestrator model decides the focus (identifier, workflow, system) or asks ONE clarifying question
  (a LangGraph interrupt), then the plan; code validates the plan and fans out with `Send`, wave by wave.
* Every subagent returns a typed Finding. External systems never get steps; they are reported from the caller's side.
* Budgets: orchestrator turns and tokens, reads and time per run (see `AdapterHub`), subagent turns and tokens.
"""

from __future__ import annotations

import json
import operator
from collections.abc import Awaitable, Callable
from typing import Annotated, Any, Literal, TypedDict

from langchain_core.runnables import RunnableConfig
from langgraph.checkpoint.memory import MemorySaver
from langgraph.graph import END, START, StateGraph
from langgraph.types import Command, Send, interrupt
from pydantic import BaseModel, Field, ValidationError

from .context import (
    VERSION,
    AgentFailedError,
    BudgetReachedError,
    RunContext,
    data_block,
    masked,
)
from .contracts.agents_schema import Clarification, SubagentTask
from .contracts.answer_schema import Answer
from .flowark_tools import ToolError
from .llm import ModelError
from .subagents import run_step

CONTEXTS: dict[str, RunContext] = {}

ORCH_SYSTEM = (
    "You are the orchestrator of Flowark's investigation. Flowark is read-only. You decide which systems to check "
    "and with which signal (logs, trace, health), and you write the final answer from typed findings."
)


class Option(BaseModel):
    id: str
    label: str


class ClarifyOut(BaseModel):
    question: str = Field(min_length=1, max_length=300)
    options: list[Option] = Field(min_length=2, max_length=6)


class FocusOut(BaseModel):
    clarify: ClarifyOut | None = None
    identifier: str | None = None
    workflowId: int | None = None
    systemId: int | None = None
    summary: str = ""


class StepOut(BaseModel):
    id: str
    systemId: int
    signal: Literal["logs", "trace", "health"]
    dependsOn: list[str] = Field(default_factory=list)
    group: int | None = None


class PlanOut(BaseModel):
    summary: str = ""
    steps: list[StepOut] = Field(default_factory=list)


class AnswerOut(BaseModel):
    headline: str = Field(min_length=1, max_length=300)
    cause: str | None = Field(default=None, max_length=1000)
    impact: str | None = Field(default=None, max_length=1000)
    causeConfidence: Literal["confirmed", "inferred", "unknown"] | None = None
    followUps: list[str] = Field(default_factory=list, max_length=10)
    assumptions: list[str] = Field(default_factory=list, max_length=10)


class State(TypedDict, total=False):
    focus: dict[str, Any]
    asked: bool
    clarification: dict[str, Any] | None
    scope: dict[str, Any]
    workflow: dict[str, Any] | None
    queries: dict[str, Any] | None
    plan: dict[str, Any]
    done: Annotated[list[str], operator.add]
    findings: Annotated[list[dict[str, Any]], operator.add]
    final: list[dict[str, Any]]


def _ctx(config: RunnableConfig) -> RunContext:
    return CONTEXTS[config["configurable"]["thread_id"]]


def dump(model: BaseModel) -> dict[str, Any]:
    return model.model_dump(mode="json", by_alias=True, exclude_none=True)


def _window(ctx: RunContext) -> dict[str, str]:
    return {"from": _iso(ctx.request.window.from_), "to": _iso(ctx.request.window.to)}


def _iso(value: Any) -> str:
    return str(value.isoformat().replace("+00:00", "Z")) if hasattr(value, "isoformat") else str(value)


def _limit(ctx: RunContext, key: str, default: int) -> int:
    value = getattr(ctx.request.limits, key, None)
    return int(value) if value else default


# ---------------------------------------------------------------- nodes


async def scope_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    await ctx.emit("progress", {"state": "started", "message": "Reading what you may see"})
    try:
        scope = await ctx.tools.list_scope()
    except ToolError as exc:
        raise AgentFailedError(exc.message) from exc
    return {"scope": dump(scope)}


async def focus_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    scope = state["scope"]
    compact = {
        "systems": [{k: s.get(k) for k in ("id", "name", "type", "boundary")} for s in scope["systems"]],
        "workflows": [{k: w.get(k) for k in ("id", "name", "description")} for w in scope["workflows"]],
        "platforms": scope.get("platforms", []),
    }
    hints = ctx.request.hints
    user = (
        f"Question: {masked(ctx.request.question, ctx)}\nEnvironment: {ctx.request.environment}\n"
        f"Hints from the user interface: {dump(hints) if hints else 'none'}\n"
        + (
            f"The user answered your clarifying question with: {state['clarification']}\n"
            if state.get("clarification")
            else ""
        )
        + data_block("flowark:scope", json.dumps(compact, ensure_ascii=False))
        + "\n\nDecide what to investigate. Ask ONE clarifying question only if the question cannot be answered without it"
        + (" (you already asked, do not ask again)" if state.get("asked") else "")
        + '. Reply with JSON: {"clarify": null or {"question": "...", "options": [{"id": "...", "label": "..."}]}, '
        '"identifier": string or null, "workflowId": int or null, "systemId": int or null, "summary": "..."}'
    )
    try:
        focus = await ctx.structured(
            role="orchestrator",
            purpose="focus",
            system=ORCH_SYSTEM,
            user=user,
            parse=FocusOut,
            budget=ctx.orchestrator_budget,
        )
    except (BudgetReachedError, ModelError) as exc:
        raise AgentFailedError(str(exc)) from exc
    if focus is None:
        raise AgentFailedError("the orchestrator's focus was invalid twice")
    if state.get("asked"):
        focus.clarify = None  # at most one clarifying question
    if hints:
        focus.identifier = focus.identifier or hints.identifier
        focus.workflowId = focus.workflowId or hints.workflowId
        focus.systemId = focus.systemId or hints.systemId
    ctx.identifier = focus.identifier
    return {"focus": dump(focus)}


def route_focus(state: State) -> str:
    return "ask" if state["focus"].get("clarify") else "resolve"


async def ask_node(state: State, config: RunnableConfig) -> State:
    clarify = state["focus"]["clarify"]
    option_id = interrupt(clarify)  # no side effects before this line: the node runs again on resume
    label = next((o["label"] for o in clarify["options"] if o["id"] == option_id), str(option_id))
    return {
        "asked": True,
        "clarification": {"question": clarify["question"], "optionId": option_id, "label": label},
    }


async def resolve_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    focus = state["focus"]
    try:
        workflow = (
            dump(await ctx.tools.get_workflow(focus["workflowId"])) if focus.get("workflowId") else None
        )
        queries = await ctx.tools.get_queries(
            identifier=focus.get("identifier"),
            workflow_id=focus.get("workflowId"),
            system_id=focus.get("systemId"),
            window=_window(ctx),
        )
    except ToolError as exc:
        raise AgentFailedError(exc.message) from exc
    return {"workflow": workflow, "queries": dump(queries)}


def _systems(state: State) -> dict[int, dict[str, Any]]:
    """Systems in play: id -> {id, name, boundary, restricted}."""
    scope = {s["id"]: s for s in state["scope"]["systems"]}
    ids: list[int] = []
    for s in (state.get("workflow") or {}).get("systems", []):
        ids.append(s["id"])
    for entry in (state.get("queries") or {}).get("systems", []):
        ids.append(entry["systemId"])
    if state["focus"].get("systemId"):
        ids.append(state["focus"]["systemId"])
    out: dict[int, dict[str, Any]] = {}
    for sid in ids:
        base = scope.get(sid) or next(
            (s for s in (state.get("workflow") or {}).get("systems", []) if s["id"] == sid), None
        )
        if base and sid not in out:
            out[sid] = {
                "id": sid,
                "name": base["name"],
                "boundary": base.get("boundary") or "internal",
                "restricted": bool(base.get("restricted")),
            }
    return out


def _default_steps(state: State, systems: dict[int, dict[str, Any]]) -> list[dict[str, Any]]:
    signal = "logs" if state["focus"].get("identifier") else "health"
    steps: list[dict[str, Any]] = []
    for sid, system in systems.items():
        if system["boundary"] != "external":
            steps.append(
                {"id": f"s{len(steps) + 1}", "systemId": sid, "signal": signal, "dependsOn": [], "group": 0}
            )
    return steps


async def plan_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    systems = _systems(state)
    workflow = state.get("workflow") or {}
    user = (
        f"Question: {masked(ctx.request.question, ctx)}\nInvestigation mode: {(state.get('queries') or {}).get('mode')}. "
        f"Identifier given: {bool(state['focus'].get('identifier'))}.\n"
        + data_block("flowark:systems", json.dumps(list(systems.values()), ensure_ascii=False))
        + data_block("flowark:connections", json.dumps(workflow.get("connections", []), ensure_ascii=False))
        + "\n\nPlan the steps. Rules: never plan a step on a system with boundary external (report it from its caller's side). "
        "Read the entry system first, then fan out. Steps with the same group run together; dependsOn lists step ids. "
        'Reply with JSON: {"summary": "...", "steps": [{"id": "s1", "systemId": 1, "signal": "logs|trace|health", '
        '"dependsOn": [], "group": 0}]}'
    )
    try:
        out = await ctx.structured(
            role="orchestrator",
            purpose="plan",
            system=ORCH_SYSTEM,
            user=user,
            parse=PlanOut,
            budget=ctx.orchestrator_budget,
        )
    except (BudgetReachedError, ModelError) as exc:
        raise AgentFailedError(str(exc)) from exc
    steps: list[dict[str, Any]] = []
    seen: set[str] = set()
    for step in out.steps if out else []:
        system = systems.get(step.systemId)
        if system is None or system["boundary"] == "external" or step.id in seen:
            continue
        seen.add(step.id)
        steps.append(step.model_dump(exclude_none=True))
    for entry in steps:  # a dependency on an unknown step would never finish
        entry["dependsOn"] = [d for d in entry.get("dependsOn", []) if d in seen and d != entry["id"]]
    if not steps:
        steps = _default_steps(state, systems)
    plan = {
        "version": VERSION,
        "runId": ctx.run_id,
        "summary": (out.summary if out else "") or "Check each system.",
        "steps": steps,
    }
    await ctx.emit("plan", plan)
    ctx.log.log("plan", content=json.dumps(plan))
    return {"plan": plan, "done": []}


def _indicators(workflow: dict[str, Any] | None, system_id: int) -> tuple[list[str], list[str]]:
    ok: list[str] = []
    bad: list[str] = []
    for c in (workflow or {}).get("connections", []):
        if system_id in (c["fromSystemId"], c["toSystemId"]):
            ok += [
                x
                for x in c.get("successIndicators", [])
                + ([c["successMessage"]] if c.get("successMessage") else [])
                if x not in ok
            ]
            bad += [x for x in c.get("failureIndicators", []) if x not in bad]
    return ok, bad


def route_waves(state: State, config: RunnableConfig) -> list[Send] | str:
    ctx = _ctx(config)
    plan = state["plan"]
    done = set(state.get("done", []))
    remaining = [s for s in plan["steps"] if s["id"] not in done]
    ready = [s for s in remaining if all(d in done for d in s.get("dependsOn", []))]
    if not ready:
        return "externals"
    systems = _systems(state)
    workflow = state.get("workflow")
    queries = state.get("queries") or {}
    by_system = {q["systemId"]: q["queries"] for q in queries.get("systems", [])}
    sub = ctx.config.limits.subagent
    sends: list[Send] = []
    for step in ready:
        system = systems[step["systemId"]]
        ok, bad = _indicators(workflow, system["id"])
        externals = [
            {"id": systems[c["toSystemId"]]["id"], "name": systems[c["toSystemId"]]["name"]}
            for c in (workflow or {}).get("connections", [])
            if c["fromSystemId"] == system["id"]
            and c["toSystemId"] in systems
            and systems[c["toSystemId"]]["boundary"] == "external"
        ]
        remaining_time = max(1, int(ctx.hub.deadline - ctx.clock())) if ctx.hub.deadline else None
        task = SubagentTask.model_validate(
            {
                "version": VERSION,
                "runId": ctx.run_id,
                "stepId": step["id"],
                "systemId": system["id"],
                "systemName": system["name"],
                "signal": step["signal"],
                "boundary": system["boundary"],
                "queries": by_system.get(system["id"], []) or None,
                "dashboards": queries.get("dashboards") or None,
                "successIndicators": ok or None,
                "failureIndicators": bad or None,
                "window": _window(ctx),
                "budgets": {
                    "reads": max(0, ctx.hub.reads_limit - ctx.hub.reads),
                    "maxTurns": _limit(ctx, "subagentMaxTurns", sub.max_turns),
                    "maxTokens": _limit(ctx, "subagentMaxTokens", sub.max_tokens),
                    **({"timeSeconds": remaining_time} if remaining_time else {}),
                },
            }
        )
        sends.append(
            Send(
                "subagent",
                {
                    "task": dump(task),
                    "step": step,
                    "system": system,
                    "externals": externals,
                    "identifier": state["focus"].get("identifier"),
                },
            )
        )
    return sends


async def subagent_node(state: dict[str, Any], config: RunnableConfig) -> State:
    ctx = _ctx(config)
    return await run_step(ctx, state)  # type: ignore[return-value]


async def join_node(state: State, config: RunnableConfig) -> State:
    return {"done": []}


def _external_finding(
    ctx: RunContext,
    system: dict[str, Any],
    calls: list[dict[str, Any]],
    findings: list[dict[str, Any]],
    contact: dict[str, Any] | None,
) -> dict[str, Any]:
    failed = next((c for c in calls if c["status"] == "failed"), None)
    call = failed or (calls[0] if calls else None)
    base: dict[str, Any] = {
        "version": VERSION,
        "runId": ctx.run_id,
        "systemId": system["id"],
        "systemName": system["name"],
        "signal": "logs",
        "sources": [],
        "linkIds": [],
        "tokens": {"input": 0, "output": 0},
    }
    if call:
        base.update(
            status=call["status"],
            confidence="confirmed",
            observedFrom=call["caller"]["name"],
            reason=(call.get("reason") or None),
            summary=(f"Seen from {call['caller']['name']}: " + (call.get("reason") or call["status"]))[:1000],
            evidence=[masked(e, ctx)[:1000] for e in call.get("evidence", [])[:3]],
        )
    elif any(f["status"] in ("ok", "failed", "affected") for f in findings):
        base.update(
            status="not_reached",
            confidence="inferred",
            summary="Our systems show no call to it in this window.",
        )
    else:
        base.update(
            status="not_checked",
            confidence="unknown",
            summary="Not checked: the calling system could not be read.",
        )
    if contact:
        base["contact"] = contact
    return base


async def externals_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    systems = _systems(state)
    external_ids = {sid for sid, s in systems.items() if s["boundary"] == "external"} | set(
        ctx.external_calls
    )
    found: list[dict[str, Any]] = []
    for sid in sorted(external_ids):
        system = systems.get(sid) or {"id": sid, "name": str(sid)}
        contact = None
        try:
            context = await ctx.tools.get_system_context(sid)
            contact = dump(context.contact) if context.contact else None
        except ToolError as exc:
            ctx.log.log("error", step="externals", status=exc.code, content=exc.message)
        finding = _external_finding(
            ctx, system, ctx.external_calls.get(sid, []), state.get("findings", []), contact
        )
        await ctx.emit("system_result", finding)
        found.append(finding)
    return {"findings": found}


# A system seen by several signals: a failure beats everything, then an effect, then a confirmed ok; "could not tell" and
# "not checked" only stand when nothing better was read (logs say ok, the trace had no spans: the row says ok).
MERGE_PRIORITY = {"failed": 0, "affected": 1, "ok": 2, "unknown": 3, "not_reached": 4, "not_checked": 5}


def merge_findings(findings: list[dict[str, Any]]) -> dict[str, Any]:
    """One row per system: the worst status wins; evidence, sources and tokens are combined."""
    best = min(findings, key=lambda f: MERGE_PRIORITY[f["status"]])
    merged = dict(best)
    merged.pop("stepId", None)
    merged["evidence"] = [e for f in findings for e in f.get("evidence", [])][:20]
    merged["sources"] = [s for f in findings for s in f.get("sources", [])]
    merged["linkIds"] = sorted({link for f in findings for link in f.get("linkIds", [])})
    merged["tokens"] = {
        "input": sum(f["tokens"]["input"] for f in findings),
        "output": sum(f["tokens"]["output"] for f in findings),
    }
    if len(findings) > 1:
        merged["summary"] = " ".join(dict.fromkeys(f["summary"] for f in findings))[:1000]
        merged.pop("signal", None)
    return merged


def _headline(rows: list[dict[str, Any]]) -> str:
    bad = [r["systemName"] for r in rows if r["status"] == "failed"]
    unchecked = [r for r in rows if r["status"] in ("unknown", "not_checked")]
    if bad:
        return f"Failed: {', '.join(bad)}"[:300]
    if unchecked:
        return f"No failure found; {len(unchecked)} of {len(rows)} systems could not be checked."
    return "No failure found."


async def answer_node(state: State, config: RunnableConfig) -> State:
    ctx = _ctx(config)
    systems = _systems(state)
    grouped: dict[int, list[dict[str, Any]]] = {}
    for f in state.get("findings", []):
        grouped.setdefault(f["systemId"], []).append(f)
    order = list(systems) + [sid for sid in grouped if sid not in systems]
    rows: list[dict[str, Any]] = []
    for sid in order:
        if sid in grouped:
            rows.append(merge_findings(grouped[sid]))
        elif sid in systems:
            system = systems[sid]
            rows.append(
                {
                    "version": VERSION,
                    "runId": ctx.run_id,
                    "systemId": sid,
                    "systemName": system["name"],
                    "status": "not_checked",
                    "confidence": "unknown",
                    "summary": "Not part of this check; use the links.",
                    "evidence": [],
                    "sources": [],
                    "linkIds": [],
                    "tokens": {"input": 0, "output": 0},
                }
            )
    compact = [
        {
            k: r.get(k)
            for k in ("systemId", "systemName", "status", "confidence", "reason", "summary", "observedFrom")
        }
        for r in rows
    ]
    user = (
        f"Question: {masked(ctx.request.question, ctx)}\n"
        + data_block("findings", masked(json.dumps(compact, ensure_ascii=False), ctx))
        + "\n\nWrite the answer from the findings only. Say where our side ends for external systems and who to contact. "
        'Reply with JSON: {"headline": "...", "cause": "...", "impact": "...", "causeConfidence": "confirmed|inferred|unknown", '
        '"followUps": ["..."], "assumptions": ["..."]}'
    )
    draft: AnswerOut | None = None
    try:
        draft = await ctx.structured(
            role="orchestrator",
            purpose="answer",
            system=ORCH_SYSTEM,
            user=user,
            parse=AnswerOut,
            budget=ctx.orchestrator_budget,
        )
    except (BudgetReachedError, ModelError) as exc:
        ctx.log.log("error", step="answer", status="fallback_headline", content=str(exc))
    answer = {
        "version": VERSION,
        "runId": ctx.run_id,
        "headline": draft.headline[:300] if draft else _headline(rows),
        "systems": rows,
        "followUps": _clip(draft.followUps) if draft else [],
        "assumptions": _clip(draft.assumptions) if draft else [],
    }
    if draft:
        answer.update(
            {
                k: v
                for k, v in (
                    ("cause", draft.cause[:1000] if draft.cause else None),
                    ("impact", draft.impact[:1000] if draft.impact else None),
                    ("causeConfidence", draft.causeConfidence),
                )
                if v
            }
        )
    try:
        checked = Answer.model_validate(answer)
    except ValidationError as exc:  # the findings are fine: never lose them to a malformed draft
        ctx.log.log("validation_failure", step="answer", content=str(exc)[:500])
        answer = {"version": VERSION, "runId": ctx.run_id, "headline": _headline(rows), "systems": rows}
        checked = Answer.model_validate(answer)
    await ctx.emit("answer", dump(checked))
    ctx.log.log("answer", content=json.dumps(answer))
    await ctx.emit("usage", usage_payload(ctx))
    return {"final": rows}


def _clip(items: list[str]) -> list[str]:
    """Follow-ups and assumptions are short lines (the contract allows 200 characters each): cut what a model wrote longer."""
    return [i.strip()[:200] for i in items if i and i.strip()][:6]


def usage_payload(ctx: RunContext) -> dict[str, Any]:
    tin, tout = ctx.usage.totals()
    source = "gateway" if ctx.usage.sources == {"gateway"} else "price_list"
    return {
        "version": VERSION,
        "runId": ctx.run_id,
        "total": {"input": tin, "output": tout},
        "agents": list(ctx.usage.agents.values()),
        "reads": ctx.hub.reads,
        "cost": {"amount": round(ctx.usage.cost, 6), "currency": "USD", "source": source},
    }


# ---------------------------------------------------------------- wiring


def build_graph() -> Any:
    g = StateGraph(State)
    g.add_node("scope", scope_node)
    g.add_node("focus", focus_node)
    g.add_node("ask", ask_node)
    g.add_node("resolve", resolve_node)
    g.add_node("plan", plan_node)
    g.add_node("subagent", subagent_node)
    g.add_node("join", join_node)
    g.add_node("externals", externals_node)
    g.add_node("answer", answer_node)
    g.add_edge(START, "scope")
    g.add_edge("scope", "focus")
    g.add_conditional_edges("focus", route_focus, {"ask": "ask", "resolve": "resolve"})
    g.add_edge("ask", "focus")
    g.add_edge("resolve", "plan")
    g.add_conditional_edges("plan", route_waves)
    g.add_edge("subagent", "join")
    g.add_conditional_edges("join", route_waves)
    g.add_edge("externals", "answer")
    g.add_edge("answer", END)
    return g.compile(checkpointer=MemorySaver())


AskUser = Callable[[Clarification], Awaitable[str]]


async def run_orchestrator(ctx: RunContext, ask_user: AskUser) -> None:
    """Runs the graph to its answer, pausing once for the user's choice when the orchestrator asks."""
    graph = build_graph()
    CONTEXTS[ctx.run_id] = ctx
    cfg = {"configurable": {"thread_id": ctx.run_id}, "recursion_limit": 80}
    try:
        result: Any = await graph.ainvoke({}, cfg)
        while result.get("__interrupt__"):
            payload = result["__interrupt__"][0].value
            clarification = Clarification.model_validate({"version": VERSION, "runId": ctx.run_id, **payload})
            await ctx.emit("clarify", dump(clarification))
            option_id = await ask_user(clarification)
            result = await graph.ainvoke(Command(resume=option_id), cfg)
    finally:
        CONTEXTS.pop(ctx.run_id, None)
