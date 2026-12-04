"""Whole runs under the default rules judge: the subagents spend no tokens, run Flowark's queries unchanged, return one short
line per row, say how much they read, and the answer carries the scope of the question."""

from __future__ import annotations

import copy
import json
from typing import Any

from evals.runner import EVALS, base_tools, load_case
from flowark_agent.adapters import ReplayAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.graph import HEADLINE_MAX, NO_LOG_LINES_NOTE, SENTENCE_MAX
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

SUBAGENTS = {"log", "trace", "health"}


class Recording(ReplayAdapter):
    """Replays recorded tool output and remembers every read it was asked for."""

    def __init__(self, tool: str, recordings: list[dict[str, Any]]) -> None:
        super().__init__(tool, recordings)
        self.requests: list[AdapterRequest] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        self.requests.append(request)
        return await super().execute(request)


def case() -> dict[str, Any]:
    return copy.deepcopy(load_case(EVALS / "cases" / "order-failed-at-payment.json"))


def script(raw: dict[str, list[Any]]) -> dict[str, list[Any]]:
    return {k: [v if isinstance(v, str) else json.dumps(v) for v in replies] for k, replies in raw.items()}


async def run(
    spec: dict[str, Any],
    *,
    recordings: list[dict[str, Any]] | None = None,
    tools: dict[str, Any] | None = None,
    **extra: Any,
) -> tuple[Any, list[Recording], FakeModel]:
    caps = {tool: list(ops) for tool, ops in spec["connectors"].items()}
    request = run_request(spec["question"], connectors=connectors(*caps.items()), **extra)
    adapters = [
        Recording(tool, recordings if recordings is not None else spec["recordings"]) for tool in caps
    ]
    model = FakeModel(script(spec["model"]), strict=False)
    out = await run_offline(
        request=request,
        tool_responses=tools or base_tools(),
        model=model,
        adapters=list(adapters),
        config=AgentConfig(),
    )
    return out, adapters, model


# --- no AI for the reads -----------------------------------------------------------------------------------------


async def test_the_subagents_call_no_model_and_the_usage_shows_only_the_orchestrator() -> None:
    out, _, model = await run(case())
    purposes = {c[1].split(":")[0] for c in model.calls}
    assert purposes == {"focus", "plan", "answer"}
    usage = out.of("usage")[0]
    assert {a["agent"] for a in usage["agents"]} == {"orchestrator"}
    assert all(r["tokens"] == {"input": 0, "output": 0} for r in out.answer["systems"])
    assert not (purposes & SUBAGENTS)


# --- the same queries as the fields form -------------------------------------------------------------------------


async def test_every_log_read_runs_the_query_flowark_built_unchanged() -> None:
    out, adapters, _ = await run(case())
    built = {(q["tool"], q["query"]) for s in base_tools()["get_queries"]["systems"] for q in s["queries"]}
    read = {(r.tool, r.query) for a in adapters for r in a.requests if r.operation.value == "search_logs"}
    planned = {s["systemId"] for s in out.of("plan")[0]["steps"]}
    wanted = {
        (q["tool"], q["query"])
        for s in base_tools()["get_queries"]["systems"]
        if s["systemId"] in planned
        for q in s["queries"]
    }
    assert read and read <= built  # nothing was rewritten or invented
    assert wanted <= read  # and every planned system's own query was run
    assert out.hub.reads == len(read)


# --- one short line per row, with what was read ------------------------------------------------------------------


async def test_rows_are_one_short_line_and_start_their_evidence_with_what_was_read() -> None:
    out, _, _ = await run(case())
    for row in out.answer["systems"]:
        if row["status"] in ("ok", "failed", "unknown") and row.get("signal") != "external":
            assert len(row["summary"]) <= 110 and "\n" not in row["summary"], row["summary"]
    payment = out.row("Payment API")
    assert payment["evidence"][0] == "3 log lines, 2 errors"
    assert payment["summary"] == "Payment API: fraud check timeout after 30000 ms"
    assert out.row("Order API")["evidence"][0] == "2 log lines, 0 errors"


async def test_each_step_says_what_it_read_when_it_finishes() -> None:
    out, _, _ = await run(case())
    finished = [
        e["data"]["message"]
        for e in out.events
        if e["type"] == "progress" and e["data"]["state"] == "finished"
    ]
    assert "Payment API: 3 log lines, 2 errors" in finished
    assert "Order API: 2 log lines, 0 errors" in finished


async def test_log_text_is_masked_in_the_row_and_its_evidence() -> None:
    spec = case()
    recordings = [
        {
            "tool": "Splunk",
            "operation": "search_logs",
            "result": [{"message": "ERROR payment failed for jane.doe@example.com card 4111 1111 1111 1111"}],
        }
    ]
    out, _, _ = await run(spec, recordings=recordings)
    row = out.row("Payment API")
    text = row["summary"] + " ".join(row["evidence"]) + row.get("reason", "")
    assert "jane.doe@example.com" not in text and "4111" not in text and "[EMAIL]" in row["summary"]


# --- the zero-rows check -----------------------------------------------------------------------------------------


async def test_when_most_systems_return_no_log_lines_the_answer_says_their_fields_may_not_carry_the_identifier() -> (
    None
):
    out, _, _ = await run(case(), recordings=[])
    assert NO_LOG_LINES_NOTE in out.answer["assumptions"]
    assert out.row("Payment API")["summary"] == "No log lines found."
    assert out.row("Payment API")["evidence"] == ["0 log lines, 0 errors"]


async def test_no_such_note_when_the_logs_have_lines() -> None:
    out, _, _ = await run(case())
    assert NO_LOG_LINES_NOTE not in out.answer.get("assumptions", [])


# --- the answer: short text and the scope of the question --------------------------------------------------------


async def test_a_long_headline_cause_and_impact_are_cut_to_short_lines() -> None:
    spec = case()
    spec["model"]["answer"] = [
        {
            "headline": "Order ORD-1 failed at the Payment API because "
            + "the fraud check timed out again and again " * 10,
            "cause": "The fraud check timed out. " * 30,
            "impact": "The order was not charged. " * 30,
            "followUps": ["one", "two", "three", "four", "five"],
        }
    ]
    out, _, _ = await run(spec)
    answer = out.answer
    assert len(answer["headline"]) <= HEADLINE_MAX and answer["headline"].endswith("…")
    assert len(answer["cause"]) <= SENTENCE_MAX and len(answer["impact"]) <= SENTENCE_MAX
    assert answer["followUps"] == ["one", "two", "three"]


async def test_the_answer_carries_the_scope_the_fields_form_would_have_sent() -> None:
    out, _, _ = await run(case())
    assert out.answer["scope"] == {
        "identifier": "ord-2026-7f3a",
        "identifierRole": "any",
        "workflowId": 1,
        "environmentId": 3,
        "window": {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"},
    }


async def test_a_question_that_named_nothing_asks_what_to_check_then_which_workflow_and_the_scope_is_the_answer() -> (
    None
):
    spec = case()
    spec["question"] = "something is broken, have a look"  # names no workflow, system or id
    spec["model"]["focus"] = [{"summary": "no focus"}]
    spec["model"]["plan"] = [{"steps": []}]
    out, _, _ = await run(spec)
    assert [c["question"] for c in out.of("clarify")][0].startswith("What should I check?")
    assert "workflowId" in out.answer["scope"]


# --- mode C: no identifier ---------------------------------------------------------------------------------------


async def test_without_an_identifier_no_log_search_runs_and_only_the_health_reads_are_made() -> None:
    spec = case()
    spec["connectors"] = {"Splunk": ["search_logs", "get_trace", "list_problems", "service_health"]}
    spec["question"] = (
        "show the trace of the workflow"  # not an issues question: the plan is the model's, logs need an id
    )
    spec["model"]["focus"] = [{"workflowId": 1, "summary": "workflow trace"}]
    spec["model"]["plan"] = [
        {
            "steps": [
                {"id": "l", "systemId": 2, "signal": "logs"},
                {"id": "t", "systemId": 2, "signal": "trace"},
                {"id": "h", "systemId": 2, "signal": "health"},
            ]
        }
    ]
    tools = copy.deepcopy(base_tools())
    tools["get_queries"]["mode"] = (
        "C"  # the per-system queries have no identifier filter: not searches to run
    )
    recordings = [
        {"tool": "Splunk", "operation": "list_problems", "result": []},
        {
            "tool": "Splunk",
            "operation": "service_health",
            "result": [{"service.name": "payment-api", "requests": 10, "failed": 0}],
        },
    ]
    out, adapters, model = await run(spec, recordings=recordings, tools=tools)
    operations = [r.operation.value for a in adapters for r in a.requests]
    assert "search_logs" not in operations and sorted(operations) == ["list_problems", "service_health"]
    logs_step = [
        e["data"]
        for e in out.events
        if e["type"] == "system_result" and e["data"].get("signal") == "logs" and e["data"]["systemId"] == 2
    ]
    assert [(f["status"], f["summary"]) for f in logs_step] == [
        ("not_checked", "No identifier: use the log links.")
    ]
    assert out.hub.reads == 2  # the skipped log step cost no read
    assert {c[1].split(":")[0] for c in model.calls} == {"focus", "plan", "answer"}
    trace = [
        e["data"] for e in out.events if e["type"] == "system_result" and e["data"].get("signal") == "trace"
    ]
    assert trace and "No trace id" in trace[0]["summary"]
