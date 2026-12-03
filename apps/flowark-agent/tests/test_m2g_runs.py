"""M2g whole runs: time phrases, errors without an identifier, problems, performance, the vague question and the new template."""

from __future__ import annotations

import copy
import json
from typing import Any

from evals.runner import base_tools
from flowark_agent.adapters import FakeAdapter, ReplayAdapter
from flowark_agent.adapters.dynatrace import DynatraceAdapter
from flowark_agent.config import AgentConfig, Dynatrace
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.graph import _success_codes
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

MS = 1_000_000


class Recording(ReplayAdapter):
    def __init__(self, tool: str, recordings: list[dict[str, Any]]) -> None:
        super().__init__(tool, recordings)
        self.requests: list[AdapterRequest] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        self.requests.append(request)
        return await super().execute(request)


class Scripted(FakeAdapter):
    """A FakeAdapter named like a tool that gives its scripted rows in order (the last repeats)."""


def script(raw: dict[str, list[Any]]) -> dict[str, list[Any]]:
    return {k: [v if isinstance(v, str) else json.dumps(v) for v in replies] for k, replies in raw.items()}


def step_plan(*steps: tuple[int, str]) -> dict[str, Any]:
    return {
        "summary": "x",
        "steps": [
            {"id": f"s{i}", "systemId": s, "signal": g, "dependsOn": []} for i, (s, g) in enumerate(steps, 1)
        ],
    }


async def run(
    question: str,
    model: dict[str, list[Any]],
    adapters: list[Any],
    caps: dict[str, list[str]],
    *,
    tools: dict[str, Any] | None = None,
    choose: str | None = None,
) -> Any:
    request = run_request(question, connectors=connectors(*caps.items()))
    return await run_offline(
        request=request,
        tool_responses=tools or base_tools(),
        model=FakeModel(script(model), strict=False),
        adapters=adapters,
        config=AgentConfig(),
        choose=choose,
    )


def queries_for(*entries: tuple[int, str, str], mode: str = "C") -> dict[str, Any]:
    tools = copy.deepcopy(base_tools())
    tools["get_queries"]["mode"] = mode
    tools["get_queries"]["systems"] = [
        {
            "systemId": sid,
            "systemName": name,
            "queries": [{"queryId": f"q-{sid}", "tool": "Splunk", "query": q, "url": "https://x"}],
        }
        for sid, name, q in entries
    ]
    return tools


# --- time phrases ------------------------------------------------------------------------------------------------


async def test_yesterday_in_the_question_is_the_window_of_queries_reads_scope_and_assumptions() -> None:
    adapter = Recording("Splunk", [])
    tools = queries_for((1, "Order API", 'index="orders" ord-1'), mode="A")
    out = await run(
        "what happened to ORD-1 yesterday?",
        {
            "focus": [{"identifier": "ORD-1", "workflowId": 1}],
            "plan": [step_plan((1, "logs"))],
            "answer": [{"headline": "Could not be confirmed: nothing found"}],
        },
        [adapter],
        {"Splunk": ["search_logs"]},
        tools=tools,
    )
    yesterday = {"from": "2026-11-04T00:00:00Z", "to": "2026-11-05T00:00:00Z"}
    assert out.queries_requests[0]["window"] == yesterday
    assert [r.window.model_dump(mode="json", by_alias=True) for r in adapter.requests] == [yesterday]
    assert out.answer["scope"]["window"] == yesterday
    assert "Window: yesterday (UTC)" in out.answer["assumptions"]


async def test_without_a_time_phrase_the_run_window_is_used_and_no_window_note_is_added() -> None:
    out = await run(
        "what happened to ORD-1?",
        {
            "focus": [{"identifier": "ORD-1", "workflowId": 1}],
            "plan": [step_plan((1, "logs"))],
            "answer": [{"headline": "Could not be confirmed: nothing found"}],
        },
        [Recording("Splunk", [])],
        {"Splunk": ["search_logs"]},
        tools=queries_for((1, "Order API", "q"), mode="A"),
    )
    assert out.queries_requests[0]["window"] == {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}
    assert not [a for a in out.answer["assumptions"] if a.startswith("Window:")]


# --- no identifier: errors of a system -------------------------------------------------------------------------


async def test_a_system_question_runs_the_errors_only_query_as_it_is_and_never_skips_the_log_step() -> None:
    tools = queries_for((2, "Payment API", 'index="payments" level=ERROR'))
    adapter = Recording(
        "Splunk",
        [
            {
                "tool": "Splunk",
                "operation": "search_logs",
                "query": 'index="payments" level=ERROR',
                "result": [{"_time": "t", "message": "ERROR stock 0 with 1 requested"}],
            }
        ],
    )
    out = await run(
        "Is Payment API healthy?",
        {
            "focus": [{"systemId": 2}],
            "plan": [step_plan((2, "logs"))],
            "answer": [{"headline": "Payment API logged 1 error"}],
        },
        [adapter],
        {"Splunk": ["search_logs"]},
        tools=tools,
    )
    assert out.queries_requests[0]["errorsOnly"] is True
    assert "identifier" not in out.queries_requests[0]
    searches = [r.query for r in adapter.requests if r.operation.value == "search_logs"]
    assert searches == ['index="payments" level=ERROR']
    row = out.row("Payment API")
    assert (row["status"], row["confidence"]) == ("failed", "confirmed")
    assert row["summary"] == "1 error line; most frequent: stock # with # requested (1)"
    assert out.answer["verdict"] == "failed"


async def test_an_id_question_keeps_the_mode_c_guard_for_systems_without_an_intent_that_reads_logs() -> None:
    # a trace question without an id has no identifier filter in its queries: the log step is not run
    tools = queries_for((2, "Payment API", "q"))
    adapter = Recording("Splunk", [])
    out = await run(
        "show the trace for Payment API",
        {
            "focus": [{"systemId": 2}],
            "plan": [step_plan((2, "logs"))],
            "answer": [{"headline": "Could not be confirmed: no trace"}],
        },
        [adapter],
        {"Splunk": ["search_logs"]},
        tools=tools,
    )
    assert not [r for r in adapter.requests if r.operation.value == "search_logs"]
    assert out.row("Payment API")["status"] == "not_checked"


# --- problems --------------------------------------------------------------------------------------------------


async def test_problems_are_read_for_at_most_eight_application_systems() -> None:
    tools = copy.deepcopy(base_tools())
    for i in range(20, 32):
        tools["list_scope"]["systems"].append(
            {"id": i, "name": f"Svc {i}", "type": "application", "boundary": "internal", "restricted": False}
        )
    adapter = Recording("Splunk", [{"tool": "Splunk", "operation": "list_problems", "result": []}])
    out = await run(
        "any alerts?",
        {
            "focus": [{"summary": "alerts"}],
            "plan": [step_plan((1, "health"))],
            "answer": [{"headline": "No open problems in the checked systems"}],
        },
        [adapter],
        {"Splunk": ["list_problems"]},
        tools=tools,
    )
    reads = [r for r in adapter.requests if r.operation.value == "list_problems"]
    assert len(reads) == 8
    assert len(out.answer["systems"]) == 8
    assert out.queries_requests == []
    assert out.answer["verdict"] == "success"
    assert out.answer["headline"] == "No open problems in the checked systems"


async def test_a_problem_that_names_a_system_is_listed_with_its_title_on_that_system_only() -> None:
    adapter = Recording(
        "Splunk",
        [
            {
                "tool": "Splunk",
                "operation": "list_problems",
                "result": [{"event.name": "Failure rate on Order API"}],
            }
        ],
    )
    out = await run(
        "Are there open problems for Order API?",
        {
            "focus": [{"systemId": 1}],
            "plan": [step_plan((1, "health"))],
            "answer": [{"headline": "Order API has an open problem"}],
        },
        [adapter],
        {"Splunk": ["list_problems"]},
    )
    row = out.row("Order API")
    assert (row["status"], row["confidence"]) == ("affected", "confirmed")
    assert row["summary"] == "1 open problem, first: Failure rate on Order API"
    assert len(out.answer["systems"]) == 1


# --- performance -------------------------------------------------------------------------------------------------


async def test_p95_is_compared_with_the_same_window_a_day_earlier_and_flagged_when_twice_as_slow() -> None:
    adapter = Scripted(
        "Splunk",
        {
            "service_health": [
                [
                    {
                        "service.name": "Payment API",
                        "requests": 1000,
                        "failed": 0,
                        "p50": 90 * MS,
                        "p95": 840 * MS,
                    }
                ],
                [
                    {
                        "service.name": "Payment API",
                        "requests": 900,
                        "failed": 0,
                        "p50": 60 * MS,
                        "p95": 210 * MS,
                    }
                ],
            ]
        },
    )
    out = await run(
        "Are requests to Payment API slow in the last 30 minutes?",
        {
            "focus": [{"systemId": 2}],
            "plan": [step_plan((2, "health"))],
            "answer": [{"headline": "Payment API is slower"}],
        },
        [adapter],
        {"Splunk": ["service_health"]},
    )
    row = out.row("Payment API")
    assert (row["status"], row["confidence"], row["summary"]) == (
        "affected",
        "inferred",
        "Payment API: p95 840 ms (yesterday 210 ms) of 1,000 requests (health checks excluded)",
    )
    now, before = adapter.requests
    assert now.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-11-05T09:30:00Z",
        "to": "2026-11-05T10:00:00Z",
    }
    assert before.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-11-04T09:30:00Z",
        "to": "2026-11-04T10:00:00Z",
    }
    assert out.hub.reads == 2
    assert out.answer["scope"]["window"] == now.window.model_dump(mode="json", by_alias=True)


async def test_the_slowest_question_ranks_the_rows_by_p95_and_says_so_in_the_headline() -> None:
    rows = [
        {"service.name": "Order API", "requests": 10, "failed": 0, "p50": 1 * MS, "p95": 120 * MS},
        {"service.name": "Payment API", "requests": 10, "failed": 0, "p50": 1 * MS, "p95": 840 * MS},
        {"service.name": "Fraud Check Lambda", "requests": 10, "failed": 0, "p50": 1 * MS, "p95": 460 * MS},
    ]
    adapter = Recording("Splunk", [{"tool": "Splunk", "operation": "service_health", "result": rows}])
    out = await run(
        "Which system is slowest in Create Payment?",
        {
            "focus": [{"workflowId": 1}],
            "plan": [step_plan((1, "health"))],
            "answer": [{"headline": "something else"}],
        },
        [adapter],
        {"Splunk": ["service_health"]},
    )
    assert [r["systemName"] for r in out.answer["systems"][:3]] == [
        "Payment API",
        "Fraud Check Lambda",
        "Order API",
    ]
    assert out.answer["headline"] == "Slowest: Payment API, p95 840 ms."


async def test_a_performance_question_without_a_spans_tool_is_not_checked_not_unknown() -> None:
    out = await run(
        "Is Payment API slow?",
        {"focus": [{"systemId": 2}], "plan": [step_plan((2, "health"))], "answer": [{"headline": "x"}]},
        [Recording("Splunk", [])],
        {"Splunk": ["search_logs"]},
    )
    assert out.row("Payment API")["status"] == "not_checked"


# --- vague ------------------------------------------------------------------------------------------------------


async def test_a_vague_question_asks_which_workflow_in_code_when_the_model_did_not_ask() -> None:
    tools = copy.deepcopy(base_tools())
    tools["list_scope"]["workflows"].append(
        {"id": 2, "name": "Refund", "description": "Refunds", "systemIds": [1]}
    )
    out = await run(
        "What is wrong?",
        {
            "focus": [{"summary": "nothing named"}, {"workflowId": 2, "summary": "Refund"}],
            "plan": [step_plan((1, "health"))],
            "answer": [{"headline": "No errors found in Refund in the last hour."}],
        },
        [Recording("Splunk", [])],
        {"Splunk": ["search_logs"]},
        tools=tools,
        choose="workflow-2",
    )
    clarify = out.of("clarify")
    assert len(clarify) == 1
    assert [o["id"] for o in clarify[0]["options"]] == ["workflow-1", "workflow-2"]


# --- a database named in a question -------------------------------------------------------------------------


async def test_a_database_question_is_infra_health_only_and_not_read_without_a_dashboard() -> None:
    tools = copy.deepcopy(base_tools())
    db = {
        "id": 9,
        "name": "Orders DB",
        "type": "database",
        "platformId": 1,
        "boundary": "internal",
        "restricted": False,
        "tags": [],
    }
    tools["list_scope"]["systems"].append(db)
    tools["get_queries"]["mode"] = "C"
    tools["get_queries"]["systems"] = [
        {
            "systemId": 9,
            "systemName": "Orders DB",
            "queries": [{"queryId": "q9", "tool": "Splunk", "query": "q9"}],
        }
    ]
    adapter = Recording("Splunk", [])
    out = await run(
        "Is Orders DB healthy?",
        {
            "focus": [{"systemId": 9}],
            "plan": [step_plan((9, "logs"))],
            "answer": [{"headline": "Could not be confirmed"}],
        },
        [adapter],
        {"Splunk": ["search_logs", "list_problems"]},
        tools=tools,
    )
    assert adapter.requests == []
    assert out.row("Orders DB")["status"] == "not_applicable"
    assert {s["signal"] for s in out.of("plan")[0]["steps"]} == {"health"}


# --- the contract carries the success codes -----------------------------------------------------------------


def test_success_codes_come_from_the_connections_touching_the_system_in_either_direction() -> None:
    workflow = base_tools()["get_workflow"]
    assert _success_codes(workflow, 1) == [200, 201]
    assert _success_codes(workflow, 2) == [200, 201]  # incoming
    assert _success_codes(workflow, 3) == []
    assert _success_codes(None, 1) == []


# --- the spans template ----------------------------------------------------------------------------------------


def test_the_dynatrace_service_health_template_asks_for_p50_and_p95() -> None:
    adapter = DynatraceAdapter(Dynatrace())
    request = AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "r",
            "stepId": "s",
            "operation": "service_health",
            "tool": "Dynatrace",
            "services": ["Payment API"],
            "window": {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"},
        }
    )
    _, dql, _ = adapter._plan(request)
    assert dql is not None
    assert "p50 = percentile(duration, 50)" in dql and "p95 = percentile(duration, 95)" in dql
    assert 'in(service.name, array("Payment API"))' in dql


# --- comparison phrases are baselines, not windows (B4) -----------------------------------------------------------


def _perf_adapter(now_p95: float, before_p95: float, requests: int = 1000) -> Scripted:
    def row(p95: float) -> list[dict[str, Any]]:
        return [
            {"service.name": "Payment API", "requests": requests, "failed": 0, "p50": 9 * MS, "p95": p95 * MS}
        ]

    return Scripted("Splunk", {"service_health": [row(now_p95), row(before_p95)]})


async def _ask_perf(question: str, adapter: Scripted) -> Any:
    return await run(
        question,
        {"focus": [{"systemId": 2}], "plan": [step_plan((2, "health"))], "answer": [{"headline": "x"}]},
        [adapter],
        {"Splunk": ["service_health"]},
    )


async def test_slower_than_yesterday_keeps_the_run_window_and_reads_yesterday_as_the_baseline() -> None:
    adapter = _perf_adapter(840, 210)
    out = await _ask_perf("Is Payment API slower than yesterday?", adapter)
    now, before = adapter.requests
    assert now.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-11-05T09:00:00Z",
        "to": "2026-11-05T10:00:00Z",
    }
    assert before.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-11-04T09:00:00Z",
        "to": "2026-11-04T10:00:00Z",
    }
    assert out.row("Payment API")["summary"].startswith("Payment API: p95 840 ms (yesterday 210 ms)")
    assert out.answer["scope"]["window"] == {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}
    assert not any(a.startswith("Window:") for a in out.answer["assumptions"])


async def test_compared_to_last_week_reads_the_window_seven_days_back_and_says_last_week() -> None:
    adapter = _perf_adapter(900, 300)
    out = await _ask_perf("Is Payment API slow compared to last week?", adapter)
    _, before = adapter.requests
    assert before.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-10-29T09:00:00Z",
        "to": "2026-10-29T10:00:00Z",
    }
    assert "(last week 300 ms)" in out.row("Payment API")["summary"]


async def test_yesterday_as_the_subject_still_replaces_the_window() -> None:
    adapter = _perf_adapter(300, 290)
    out = await _ask_perf("Was Payment API slow yesterday?", adapter)
    now, _ = adapter.requests
    assert now.window.model_dump(mode="json", by_alias=True) == {
        "from": "2026-11-04T00:00:00Z",
        "to": "2026-11-05T00:00:00Z",
    }
    assert "Window: yesterday (UTC)" in out.answer["assumptions"]


# --- probe noise (B3) ---------------------------------------------------------------------------------------------


async def test_a_handful_of_real_requests_is_not_judged() -> None:
    out = await _ask_perf("Is Payment API slow right now?", _perf_adapter(7911, 100, requests=4))
    row = out.row("Payment API")
    assert (row["status"], row["confidence"]) == ("ok", "inferred")
    assert row["summary"] == "Payment API: Only 4 requests in the window; p95 not judged"


def test_the_dynatrace_service_health_template_leaves_probe_spans_out() -> None:
    from flowark_agent.adapters.dynatrace import _HEALTH_DQL

    dql = _HEALTH_DQL.format(services='"Payment API"')
    for word in ("health", "actuator", "readiness", "liveness", "/ping", "metrics", "favicon"):
        assert f'contains(span.name, "{word}", caseSensitive: false)' in dql
    assert "isNull(span.name) or not (" in dql
