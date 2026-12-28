"""One question, several checks: the health_check intent, hints that win, and the checks of a row."""

from __future__ import annotations

import copy
from typing import Any

from test_m2g_runs import queries_for, script

from evals.runner import base_tools
from flowark_agent.adapters import FakeAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.intent import detect_intent
from flowark_agent.llm import FakeModel

CAPS = ["search_logs", "service_health", "list_problems", "get_dashboard", "run_panel_query"]


def intent(question: str, **scope: Any) -> str:
    args = {"identifier": None, "workflow_id": 1, "system_id": None, **scope}
    return detect_intent(question, **args)


def test_two_kinds_of_check_are_a_health_check() -> None:
    assert (
        intent("Check every system in Place Order: response times, error logs and open problems.")
        == "health_check"
    )
    assert (
        intent(
            "Is Payment API healthy? Check response time, error logs and open problems.",
            workflow_id=None,
            system_id=2,
        )
        == "health_check"
    )
    assert intent("Any errors or problems?", workflow_id=None) == "health_check"


def test_one_kind_keeps_its_intent_and_an_id_wins() -> None:
    assert intent("Which system is slowest?") == "performance"
    assert intent("Any open problems?") == "problems"
    assert intent("Did anything fail in Place Order, any errors?") == "workflow_issues"
    assert intent("Any latency problems?") == "problems" or intent("Any latency problems?") == "performance"
    assert intent("errors and response time of ORD-1", identifier="ORD-1") == "trace"


def big_tools(count: int = 10) -> dict[str, Any]:
    tools = copy.deepcopy(base_tools())
    template = tools["list_scope"]["systems"][0]
    systems = [
        {**template, "id": i, "name": f"Service {i}", "type": "application", "boundary": "internal"}
        for i in range(1, count + 1)
    ]
    tools["list_scope"]["systems"] = systems
    tools["list_scope"]["workflows"] = [
        {"id": 1, "name": "Big Flow", "systemIds": [s["id"] for s in systems]}
    ]
    tools["get_workflow"] = {
        **tools["get_workflow"],
        "name": "Big Flow",
        "systems": systems,
        "connections": [],
    }
    queries = queries_for(*[(i, f"Service {i}", f"errors of {i}") for i in range(1, count + 1)])
    tools["get_queries"] = queries["get_queries"]
    tools["get_system_context"] = {**tools["get_system_context"], "dashboards": []}
    return tools


async def check(
    question: str,
    adapter: FakeAdapter,
    tools: dict[str, Any],
    *,
    reads: int = 200,
    focus: dict[str, Any] | None = None,
    **extra: Any,
) -> Any:
    request = run_request(question, connectors=connectors(("Splunk", CAPS)), limits={"reads": reads}, **extra)
    model = FakeModel(
        script(
            {
                "focus": [{"workflowId": 1} if focus is None else focus],
                "plan": [{"summary": "x", "steps": []}],
                "answer": [{"headline": "All good"}],
            }
        )
    )
    return await run_offline(
        request=request, tool_responses=tools, model=model, adapters=[adapter], config=AgentConfig()
    )


def healthy_adapter(**over: Any) -> FakeAdapter:
    script_: dict[str, list[Any]] = {
        "search_logs": [[]],
        "service_health": [[{"service.name": "x", "requests": 100, "failed": 0, "p95": 210_000_000}]],
        "list_problems": [[]],
    }
    script_.update(over)
    return FakeAdapter("Splunk", script_)


QUESTION = "Check every system in Big Flow: response times, error logs and open problems."


async def test_every_system_is_checked_past_the_limit_of_eight() -> None:
    out = await check(QUESTION, healthy_adapter(), big_tools(10))
    rows = out.answer["systems"]
    assert len(rows) == 10
    for row in rows:
        kinds = {c["kind"]: c for c in row["checks"]}
        assert set(kinds) == {"errors", "response_time", "problems", "dashboard"}
        assert kinds["errors"]["status"] == "ok"
        assert kinds["response_time"]["value"] == "p95 210 ms"
        assert kinds["problems"]["status"] == "ok"
        assert kinds["dashboard"]["status"] == "not_applicable"
        assert row["status"] == "ok"
    assert out.answer["verdict"] == "success"
    assert any("dashboard" in a.lower() for a in out.answer["assumptions"])


async def test_a_database_without_a_dashboard_never_claims_it_has_no_logs() -> None:
    tools = big_tools(2)
    tools["list_scope"]["systems"][1]["type"] = "database"
    out = await check(QUESTION, healthy_adapter(), tools)
    database = next(r for r in out.answer["systems"] if r["systemName"] == "Service 2")
    assert database["status"] == "not_applicable"
    assert "No logs" not in database["summary"]
    assert "not checked" in database["summary"].lower()


async def test_row_status_is_the_worst_check() -> None:
    adapter = healthy_adapter(
        search_logs=[[{"message": "ERROR payment failed 1"}]],
        list_problems=[[{"event.name": "High failure rate on Service 1", "affected": "Service 1"}]],
    )
    out = await check(QUESTION, adapter, big_tools(1))
    row = out.answer["systems"][0]
    checks = {c["kind"]: c["status"] for c in row["checks"]}
    assert checks["errors"] == "failed"
    assert checks["problems"] == "affected"
    assert row["status"] == "failed"
    assert out.answer["verdict"] == "failed"


async def test_a_check_that_could_not_be_read_is_never_ok() -> None:
    adapter = healthy_adapter(
        list_problems=[{"error": "unauthorized", "message": "Dynatrace: insufficient_scope"}]
    )
    out = await check(QUESTION, adapter, big_tools(1))
    row = out.answer["systems"][0]
    problems = next(c for c in row["checks"] if c["kind"] == "problems")
    assert problems["status"] == "unknown"
    assert "insufficient_scope" in problems["note"]
    assert row["status"] == "unknown"
    assert out.answer["verdict"] == "unclear"
    assert "not fully checked" in out.answer["headline"]


async def test_when_the_reads_run_out_the_rest_says_not_checked() -> None:
    out = await check(QUESTION, healthy_adapter(), big_tools(10), reads=6)
    rows = out.answer["systems"]
    assert len(rows) == 10
    assert all(
        r["status"] != "ok" or all(c["status"] in ("ok", "not_applicable") for c in r["checks"]) for r in rows
    )
    assert any(
        all(c["status"] == "not_checked" for c in r["checks"] if c["kind"] != "dashboard") for r in rows
    )
    assert out.answer["verdict"] == "unclear"


async def test_a_failed_baseline_leaves_response_time_unknown() -> None:
    adapter = healthy_adapter(
        service_health=[
            [{"requests": 100, "failed": 0, "p95": 210_000_000}],
            {"error": "other", "message": "Dynatrace: boom"},
        ]
    )
    out = await check(QUESTION, adapter, big_tools(1))
    check_ = next(c for c in out.answer["systems"][0]["checks"] if c["kind"] == "response_time")
    assert check_["status"] == "unknown"
    assert out.answer["systems"][0]["status"] == "unknown"


async def test_the_whole_product_gets_one_query_per_system() -> None:
    out = await check("Any errors or open problems?", healthy_adapter(), big_tools(10), focus={})
    assert len(out.answer["systems"]) == 10
    assert sorted(b["systemId"] for b in out.queries_requests) == list(range(1, 11))
    assert all(b["errorsOnly"] is True for b in out.queries_requests)


# --- hints win -------------------------------------------------------------------------------------------------


async def test_hints_win_over_the_models_choice() -> None:
    tools = big_tools(3)
    out = await check(
        "Is it healthy? Check errors and problems.",
        healthy_adapter(),
        tools,
        focus={"workflowId": 99, "systemId": 1},
        hints={"systemId": 2},
    )
    assert [r["systemName"] for r in out.answer["systems"]] == ["Service 2"]
    assert out.answer["scope"] == {"systemId": 2, "environmentId": 3, "window": out.answer["scope"]["window"]}
    assert not out.of("clarify")


async def test_a_hinted_identifier_and_workflow_replace_the_models() -> None:
    out = await check(
        "what happened to it?",
        healthy_adapter(),
        big_tools(2),
        focus={"workflowId": 5, "identifier": "ORD-9"},
        hints={"identifier": "ORD-1", "workflowId": 1},
    )
    assert out.answer["scope"]["identifier"] == "ORD-1"
    assert out.answer["scope"]["workflowId"] == 1
