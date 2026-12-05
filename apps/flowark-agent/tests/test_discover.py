"""An id with no workflow or system (Flowark's mode B): one aggregated read finds the systems; and a slowness question about an id
reads the trace (or the service view) and names the slowest system."""

from __future__ import annotations

import copy
import json
from typing import Any

from evals.runner import base_tools
from flowark_agent.adapters import ReplayAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

MS = 1_000_000
AGG = {
    "queryId": "q-all",
    "tool": "Splunk",
    "query": 'search index=* "gen-134521-5-order"',
    "url": "https://splunk.example.com/?q=all",
}
TRACE = "4bf92f3577b34da6a3ce929d0e0e4736"


class Recording(ReplayAdapter):
    def __init__(self, tool: str, recordings: list[dict[str, Any]]) -> None:
        super().__init__(tool, recordings)
        self.requests: list[AdapterRequest] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        self.requests.append(request)
        return await super().execute(request)


def mode_b() -> dict[str, Any]:
    b = copy.deepcopy(base_tools()["get_queries"])
    b.update(mode="B", systems=[], aggregated=AGG, missing=[])
    return b


def tools_with(*queries: dict[str, Any], second_workflow: bool = False) -> dict[str, Any]:
    tools = copy.deepcopy(base_tools())
    tools["get_queries"] = list(queries)
    if second_workflow:
        tools["list_scope"]["workflows"].append(
            {"id": 2, "name": "Refund", "description": "Refunds", "systemIds": [1, 2]}
        )
    return tools


def line(service: str, message: str = "request handled", **extra: Any) -> dict[str, Any]:
    return {"_time": "2026-11-05T09:14:00Z", "service.name": service, "message": message, **extra}


def plan(*steps: tuple[int, str]) -> dict[str, Any]:
    return {
        "summary": "x",
        "steps": [
            {"id": f"s{i}", "systemId": s, "signal": g, "dependsOn": []} for i, (s, g) in enumerate(steps, 1)
        ],
    }


async def go(
    question: str,
    focus: dict[str, Any],
    tools: dict[str, Any],
    recordings: list[dict[str, Any]],
    steps: tuple[tuple[int, str], ...] = ((1, "logs"), (2, "logs")),
    caps: dict[str, list[str]] | None = None,
) -> tuple[Any, Recording]:
    caps = caps or {"Splunk": ["search_logs"]}
    adapters = [Recording(tool, recordings) for tool in caps]
    model = FakeModel(
        {
            "focus": [json.dumps(focus)],
            "plan": [json.dumps(plan(*steps))],
            "answer": [json.dumps({"headline": "Success: no system with logs shows an error."})],
        },
        strict=False,
    )
    out = await run_offline(
        request=run_request(question, connectors=connectors(*caps.items())),
        tool_responses=tools,
        model=model,
        adapters=list(adapters),
        config=AgentConfig(),
    )
    return out, adapters[0]


ID_FOCUS = {"identifier": "gen-134521-5-order", "summary": "a correlation id"}
QUESTION = "What happened to correlation id gen-134521-5-order?"


def agg_recordings(*rows: dict[str, Any]) -> list[dict[str, Any]]:
    return [{"tool": "Splunk", "operation": "search_logs", "query": AGG["query"], "result": list(rows)}]


# --- mode B ----------------------------------------------------------------------------------------------------------


async def test_an_id_alone_runs_the_aggregated_query_once_and_scopes_to_the_one_workflow_that_holds_the_systems() -> (
    None
):
    tools = tools_with(mode_b(), base_tools()["get_queries"])
    recordings = agg_recordings(line("order-api"), line("payment-api")) + [
        {"tool": "Splunk", "operation": "search_logs", "result": [line("x", "request handled, HTTP 201")]}
    ]
    out, splunk = await go(QUESTION, ID_FOCUS, tools, recordings)
    assert splunk.requests[0].query == AGG["query"] and splunk.requests[0].stepId == "discover"
    assert (
        out.answer["scope"]["workflowId"] == 1 and out.answer["scope"]["identifier"] == "gen-134521-5-order"
    )
    assert out.answer["systems"] and out.hub.reads >= 2
    first, second = out.queries_requests
    assert first.get("workflowId") is None and first["identifierRole"] == "any"
    assert second["workflowId"] == 1 and second["identifierRole"] == "any"
    assert any("Scoped to workflow Create Payment" in a for a in out.answer["assumptions"])


async def test_with_no_single_workflow_the_rows_are_the_matched_systems_from_the_one_read() -> None:
    tools = tools_with(mode_b(), second_workflow=True)
    out, splunk = await go(
        QUESTION,
        ID_FOCUS,
        tools,
        agg_recordings(
            line("order-api"), line("order-api", "ERROR stock reservation answered 409"), line("payment-api")
        ),
    )
    assert out.hub.reads == 1 and len(splunk.requests) == 1  # the aggregated read only
    rows = {r["systemName"]: r for r in out.answer["systems"]}
    assert set(rows) == {"Order API", "Payment API"}
    assert rows["Order API"]["status"] == "failed" and rows["Payment API"]["status"] == "ok"
    assert "workflowId" not in out.answer["scope"] and out.answer["scope"]["identifierRole"] == "any"
    assert rows["Order API"]["sources"][0]["queryId"] == "q-all"
    assert out.answer["verdict"] == "failed"


async def test_lines_that_name_no_known_service_are_reported_not_dropped() -> None:
    tools = tools_with(mode_b(), second_workflow=True)
    out, _ = await go(
        QUESTION, ID_FOCUS, tools, agg_recordings(line("mystery-service"), line("mystery-service"))
    )
    assert out.hub.reads == 1  # a query existed, so one read was made
    assert out.answer["verdict"] == "unclear"
    assert any(
        "2 log lines matched but none could be tied to a system" in a for a in out.answer["assumptions"]
    )


async def test_an_id_found_nowhere_is_unclear_after_one_read() -> None:
    tools = tools_with(mode_b(), second_workflow=True)
    out, _ = await go(
        "What happened to ORD-DOESNOTEXIST?", {"identifier": "ORD-DOESNOTEXIST"}, tools, agg_recordings()
    )
    assert out.hub.reads == 1 and out.answer["verdict"] == "unclear"


async def test_a_failed_aggregated_read_says_so_and_keeps_the_links() -> None:
    tools = tools_with(mode_b(), second_workflow=True)
    failing = [
        {
            "tool": "Splunk",
            "operation": "search_logs",
            "query": AGG["query"],
            "result": {"error": {"code": "auth", "message": "no", "retryable": False}},
        }
    ]
    out, _ = await go("What happened to ORD-1?", {"identifier": "ORD-1"}, tools, failing)
    assert out.answer["verdict"] == "unclear"
    assert any("could not be read" in a for a in out.answer["assumptions"])


# --- why was order X slow ---------------------------------------------------------------------------------------------


def span(service: str, name: str, ms: float, start: int) -> dict[str, Any]:
    return {
        "start_time": f"2026-11-05T09:14:0{start}Z",
        "service.name": service,
        "span.name": name,
        "duration": ms * MS,
        "request.is_failed": False,
    }


SLOW_FOCUS = {"identifier": "ORD-F58611", "workflowId": 1, "summary": "an order"}
LOGS = [
    {
        "tool": "Splunk",
        "operation": "search_logs",
        "result": [line("x", "request handled, HTTP 201", trace_id=TRACE)],
    }
]
CAPS = {"Splunk": ["search_logs", "get_trace", "service_health"]}
SLOW_Q = "Why was order ORD-F58611 slow?"


async def test_why_was_it_slow_names_the_slowest_span_per_system_and_the_slowest_system() -> None:
    spans = [
        span("order-api", "POST /orders", 300, 0),
        span("order-api", "POST /orders/confirm", 120, 1),
        span("payment-api", "POST /pay", 840, 2),
    ]
    recordings = LOGS + [{"tool": "Splunk", "operation": "get_trace", "result": spans}]
    out, splunk = await go(SLOW_Q, SLOW_FOCUS, tools_with(base_tools()["get_queries"]), recordings, caps=CAPS)
    rows = {r["systemName"]: r for r in out.answer["systems"]}
    assert rows["Order API"]["summary"] == "Order API: slowest span POST /orders 300 ms"
    assert rows["Payment API"]["summary"] == "Payment API: slowest span POST /pay 840 ms"
    assert out.answer["headline"] == "Slowest: Payment API, POST /pay 840 ms."
    assert (
        sum(1 for r in splunk.requests if r.operation.value == "get_trace") == 1
    )  # read once for every system


async def test_without_spans_the_response_times_come_from_the_service_view_with_one_assumption() -> None:
    health = [{"service.name": "Order API", "requests": 12, "failed": 0, "p50": 50 * MS, "p95": 210 * MS}]
    recordings = LOGS + [
        {"tool": "Splunk", "operation": "get_trace", "result": []},
        {"tool": "Splunk", "operation": "service_health", "result": health},
    ]
    out, _ = await go(SLOW_Q, SLOW_FOCUS, tools_with(base_tools()["get_queries"]), recordings, caps=CAPS)
    note = "No trace spans were found for this order; response times come from the service view."
    assert out.answer["assumptions"].count(note) == 1
    assert out.row("Order API")["summary"] == "Order API: p95 210 ms of 12 requests (health checks excluded)"
    assert out.answer["headline"] == "Slowest: Order API, p95 210 ms."


async def test_without_any_duration_the_answer_never_claims_there_was_no_slowness() -> None:
    only_logs = [
        {"tool": "Splunk", "operation": "search_logs", "result": [line("x", "request handled, HTTP 201")]}
    ]
    out, _ = await go(SLOW_Q, SLOW_FOCUS, tools_with(base_tools()["get_queries"]), only_logs)
    assert out.answer["headline"] == "No errors found; response time could not be judged."
    assert "no slowness" not in json.dumps(out.answer).lower()
