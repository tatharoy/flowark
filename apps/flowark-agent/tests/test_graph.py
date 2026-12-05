from __future__ import annotations

import copy
import json
from typing import Any

import pytest

from evals.runner import base_tools
from flowark_agent.adapters import FakeAdapter
from flowark_agent.config import AgentConfig, AgentLimits, Limits, Subagents
from flowark_agent.context import AgentFailedError
from flowark_agent.graph import merge_findings
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

# These tests exercise the graph with a scripted model judging each system (`agent.subagents.judge: model`, kept for
# experiments); the default rules judge is covered in test_rules.py and test_rules_runs.py.
MODEL_JUDGE = Subagents(judge="model")

FOCUS = {"identifier": "ord-1", "workflowId": 1}
JUDGE_OK = {"status": "ok", "confidence": "confirmed", "summary": "fine", "evidence": []}
ANSWER = {"headline": "done"}
PLAN1 = {"steps": [{"id": "s1", "systemId": 2, "signal": "logs"}]}


def model(**script: Any) -> FakeModel:
    base: dict[str, Any] = {"focus": [FOCUS], "plan": [PLAN1], "log": [JUDGE_OK], "answer": [ANSWER]}
    base.update(script)
    return FakeModel(
        {k: [v if isinstance(v, (str, tuple)) else json.dumps(v) for v in vals] for k, vals in base.items()}
    )


def splunk(rows: list[dict[str, Any]] | None = None) -> FakeAdapter:
    return FakeAdapter(
        "Splunk",
        {
            "search_logs": [rows or [{"message": "ok"}]],
            "get_trace": [[{"span": "a"}]],
            "list_problems": [[]],
            "service_health": [[{"state": "ok"}]],
        },
    )


async def run(
    m: FakeModel,
    *,
    caps: list[str] | None = None,
    limits: dict[str, Any] | None = None,
    config: AgentConfig | None = None,
    tools: dict[str, Any] | None = None,
    adapter: FakeAdapter | None = None,
    **extra: Any,
) -> Any:
    request = run_request(
        "q",
        connectors=connectors(("Splunk", ["search_logs"] if caps is None else caps)),
        limits=limits,
        **extra,
    )
    return await run_offline(
        request=request,
        tool_responses=tools or base_tools(),
        model=m,
        adapters=[adapter or splunk()],
        config=(config or AgentConfig()).model_copy(update={"subagents": MODEL_JUDGE}),
    )


async def test_events_are_plan_progress_results_answer_usage_with_cost() -> None:
    out = await run(model())
    kinds = [e["type"] for e in out.events]
    assert kinds[0] == "progress" and "plan" in kinds and kinds[-3:] == ["answer", "usage", "trace"]
    usage = out.of("usage")[0]
    assert usage["total"]["input"] > 0 and usage["reads"] == 1 and usage["cost"]["source"] == "price_list"
    assert {a["agent"] for a in usage["agents"]} == {"orchestrator", "log"}


async def test_models_per_role_default_and_request_override() -> None:
    m = model()
    await run(m, models={"log": "my-small-model"})
    used = {purpose.split(":")[0]: name for name, purpose, _, _ in m.calls}
    assert used["focus"] == "claude-sonnet-5-5" and used["log"] == "my-small-model"


async def test_orchestrator_turn_limit_stops_the_run_with_a_fallback() -> None:
    config = AgentConfig(limits=Limits(orchestrator=AgentLimits(max_turns=1, max_tokens=60000)))
    with pytest.raises(AgentFailedError):
        await run(model(), config=config)


async def test_orchestrator_token_limit_makes_the_answer_deterministic() -> None:
    config = AgentConfig(limits=Limits(orchestrator=AgentLimits(max_turns=12, max_tokens=130)))
    m = model(focus=[(json.dumps(FOCUS), 60, 10)], plan=[(json.dumps(PLAN1), 60, 10)])
    out = await run(m, config=config)
    assert out.answer["headline"].startswith("Success:") and "answer" not in [c[1] for c in m.calls]
    assert out.answer["verdict"] == "success"


async def test_subagent_turn_and_token_limits_give_unknown_with_what_it_has() -> None:
    config = AgentConfig(limits=Limits(subagent=AgentLimits(max_turns=6, max_tokens=100)))
    out = await run(model(log=[(json.dumps(JUDGE_OK), 500, 20)]), config=config)
    # the call itself is allowed (tokens are checked before a call); a second call would be refused
    assert out.row("Payment API")["status"] == "ok"
    out = await run(model(log=[("not json", 500, 20), json.dumps(JUDGE_OK)]), config=config)
    row = out.row("Payment API")
    assert row["status"] == "unknown" and row["checkError"]["code"] == "budget_reached"


async def test_time_budget_exhausted_marks_unchecked_systems() -> None:
    request = run_request("q", connectors=connectors(("Splunk", ["search_logs"])), limits={"timeSeconds": 1})
    from flowark_agent import harness

    original = harness.time.monotonic
    harness.time.monotonic = lambda: original() - 100  # type: ignore[attr-defined,assignment]  # deadline already past
    try:
        out = await run_offline(
            request=request, tool_responses=base_tools(), model=model(), adapters=[splunk()]
        )
    finally:
        harness.time.monotonic = original  # type: ignore[attr-defined]
    row = out.row("Payment API")
    assert row["status"] == "not_checked" and "Time budget" in row["checkError"]["message"]


async def test_restricted_system_is_links_only() -> None:
    tools = base_tools()
    tools = copy.deepcopy(tools)
    for s in tools["list_scope"]["systems"]:
        if s["id"] == 2:
            s["restricted"] = True
    out = await run(model(), tools=tools)
    row = out.row("Payment API")
    assert row["status"] == "not_checked" and out.hub.reads == 0  # type: ignore[union-attr]


async def test_system_without_a_readable_tool_is_not_checked_with_its_links() -> None:
    out = await run(model(), caps=[])
    row = out.row("Payment API")
    assert row["status"] == "not_checked" and row["linkIds"] == ["q-payment"]


async def test_plan_is_sanitised_unknown_systems_dependencies_and_empty_plans() -> None:
    plan = {
        "steps": [
            {"id": "a", "systemId": 99, "signal": "logs"},
            {"id": "b", "systemId": 2, "signal": "logs", "dependsOn": ["zzz", "b"]},
            {"id": "b", "systemId": 1, "signal": "logs"},
        ]
    }
    out = await run(model(plan=[plan]))
    steps = out.of("plan")[0]["steps"]
    assert [(s["id"], s["systemId"]) for s in steps] == [("b", 2)] and steps[0].get("dependsOn") in (None, [])
    out = await run(model(plan=[{"steps": []}]))
    assert {s["systemId"] for s in out.of("plan")[0]["steps"]} == {1, 2, 3}  # default: every internal system


async def test_plan_with_a_dependency_cycle_ends_without_hanging() -> None:
    plan = {
        "steps": [
            {"id": "a", "systemId": 1, "signal": "logs", "dependsOn": ["b"]},
            {"id": "b", "systemId": 2, "signal": "logs", "dependsOn": ["a"]},
        ]
    }
    out = await run(model(plan=[plan]))
    assert out.row("Order API")["status"] == "not_checked"


async def test_trace_and_health_steps_use_their_own_operations_and_merge_into_one_row() -> None:
    plan = {
        "steps": [
            {"id": "a", "systemId": 2, "signal": "logs"},
            {"id": "b", "systemId": 2, "signal": "trace", "dependsOn": ["a"]},
            {"id": "c", "systemId": 2, "signal": "health"},
        ]
    }
    judge_bad = {
        "status": "failed",
        "confidence": "confirmed",
        "summary": "span failed",
        "reason": "span error",
    }
    m = model(plan=[plan], trace=[judge_bad], health=[JUDGE_OK])
    with_trace = splunk([{"message": "ok", "trace_id": "4bf92f3577b34da6a3ce929d0e0e4736"}])
    out = await run(
        m, caps=["search_logs", "get_trace", "list_problems", "service_health"], adapter=with_trace
    )
    rows = [r for r in out.answer["systems"] if r["systemName"] == "Payment API"]
    assert len(rows) == 1 and rows[0]["status"] == "failed" and rows[0]["reason"] == "span error"
    assert len(out.of("system_result")) == 4 + 0 or len(out.of("system_result")) >= 3
    kinds = {c[1].split(":")[0] for c in m.calls}
    assert {"log", "trace", "health"} <= kinds and out.hub.reads == 4  # type: ignore[union-attr]


async def test_health_step_reads_dashboards_and_counts_each_panel_as_a_read() -> None:
    tools = copy.deepcopy(base_tools())
    tools["get_queries"]["dashboards"] = [{"name": "Kafka lag", "tool": "Splunk", "ref": "uid"}]
    request = run_request(
        "q", connectors=connectors(("Splunk", ["list_problems", "get_dashboard", "run_panel_query"]))
    )
    adapter = FakeAdapter(
        "Splunk",
        {
            "list_problems": [[]],
            "get_dashboard": [[{"name": "lag", "query": "q"}]],
            "run_panel_query": [[{"value": 5}]],
        },
    )
    m = model(plan=[{"steps": [{"id": "h", "systemId": 2, "signal": "health"}]}])
    out = await run_offline(
        request=request,
        tool_responses=tools,
        model=m,
        adapters=[adapter],
        config=AgentConfig(subagents=MODEL_JUDGE),
    )
    assert out.hub.reads == 4 and "lag" in m.calls[2][3]  # type: ignore[union-attr]  # problems, dashboard, panel, panel a day earlier


def test_merge_findings_worst_status_wins() -> None:
    def f(status: str) -> dict[str, Any]:
        return {
            "version": "flowark/v1",
            "runId": "r",
            "systemId": 1,
            "systemName": "S",
            "signal": "logs",
            "status": status,
            "confidence": "confirmed",
            "summary": status,
            "evidence": [],
            "sources": [],
            "linkIds": [],
            "tokens": {"input": 1, "output": 2},
        }

    merged = merge_findings([f("ok"), f("failed"), f("unknown")])
    assert merged["status"] == "failed" and merged["tokens"] == {"input": 3, "output": 6}
    assert merge_findings([f("not_checked"), f("ok")])["status"] == "ok"
    assert (
        merge_findings([f("ok"), f("failed")])["summary"] == "failed"
    )  # one line: the winning row's, not a paragraph


async def test_hints_prefill_the_scope() -> None:
    m = model(focus=[{"summary": "no focus"}])
    out = await run(m, hints={"identifier": "ord-9", "workflowId": 1})
    assert out.of("plan") and "ord-9" in m.calls[0][3]
