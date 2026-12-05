"""M2e (docs/design/ai-agents.md 4c): identifier kinds, signals by system type, the verdict and how the answer is worded."""

from __future__ import annotations

import copy
import json
from typing import Any

from evals.runner import EVALS, base_tools, load_case
from flowark_agent.adapters import ReplayAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel
from flowark_agent.systemkind import NOT_APPLICABLE_SUMMARY

NEUTRAL = "Health of Orders DB and Kafka Order Events was not read: no system dashboard is attached."


class Recording(ReplayAdapter):
    def __init__(self, tool: str, recordings: list[dict[str, Any]]) -> None:
        super().__init__(tool, recordings)
        self.requests: list[AdapterRequest] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        self.requests.append(request)
        return await super().execute(request)


def system(sid: int, name: str, kind: str) -> dict[str, Any]:
    return {
        "id": sid,
        "name": name,
        "type": kind,
        "platformId": 1,
        "boundary": "internal",
        "restricted": False,
        "tags": [],
    }


def tools_with_infrastructure() -> dict[str, Any]:
    """The ShopFlark-style recorded tools plus an Orders DB (database) and Kafka Order Events (messaging)."""
    tools = copy.deepcopy(base_tools())
    db, kafka = system(9, "Orders DB", "database"), system(7, "Kafka Order Events", "messaging")
    tools["list_scope"]["systems"] += [db, kafka]
    tools["get_workflow"]["systems"] += [db, kafka]
    for sid, name, query_id in ((9, "Orders DB", "q-orders-db"), (7, "Kafka Order Events", "q-kafka")):
        tools["get_queries"]["systems"].append(
            {
                "systemId": sid,
                "systemName": name,
                "queries": [{"queryId": query_id, "tool": "Splunk", "query": f'index="{query_id}" id="x"'}],
            }
        )
    return tools


def healthy_recordings(tools: dict[str, Any]) -> list[dict[str, Any]]:
    out = []
    for entry in tools["get_queries"]["systems"]:
        if entry["systemId"] in (1, 2, 3):
            for q in entry["queries"]:
                out.append(
                    {
                        "tool": q["tool"],
                        "operation": "search_logs",
                        "query": q["query"],
                        "result": [{"_time": "2026-11-05T09:14:00Z", "message": "request handled, HTTP 201"}],
                    }
                )
    return out


def plan(*steps: tuple[int, str]) -> dict[str, Any]:
    return {
        "summary": "Check each system.",
        "steps": [
            {"id": f"s{i}", "systemId": sid, "signal": sig, "dependsOn": [], "group": 0}
            for i, (sid, sig) in enumerate(steps, 1)
        ],
    }


def model_script(
    *, answer: dict[str, Any], steps: list[tuple[int, str]], focus: dict[str, Any] | None = None
) -> dict[str, Any]:
    return {
        "focus": [focus or {"identifier": "ORD-F58611", "workflowId": 1, "summary": "an order"}],
        "plan": [plan(*steps)],
        "answer": [answer],
    }


async def run(
    question: str,
    model: dict[str, Any],
    tools: dict[str, Any],
    recordings: list[dict[str, Any]],
    caps: dict[str, list[str]] | None = None,
) -> tuple[Any, list[Recording], FakeModel]:
    caps = caps or {"Splunk": ["search_logs"], "Datadog": ["search_logs"]}
    request = run_request(question, connectors=connectors(*caps.items()))
    adapters = [Recording(tool, recordings) for tool in caps]
    fake = FakeModel(
        {k: [v if isinstance(v, str) else json.dumps(v) for v in replies] for k, replies in model.items()},
        strict=False,
    )
    out = await run_offline(
        request=request, tool_responses=tools, model=fake, adapters=list(adapters), config=AgentConfig()
    )
    return out, adapters, fake


SUCCESS_ANSWER = {
    "headline": "Success: Order API accepted the order and Payment API answered 201; no system with logs shows an error.",
    "cause": "Nothing failed.",
    "impact": "None.",
    "causeConfidence": "confirmed",
    "followUps": ["Check Orders DB for this order"],
    "assumptions": ["Kafka Order Events has no logs, so its health is unknown"],
}


# --- signals by system type ---------------------------------------------------------------------------------------


async def test_databases_and_brokers_get_health_steps_only_even_when_the_model_plans_logs_for_them() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (9, "logs"), (7, "trace"), (3, "logs")]
    )
    out, adapters, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    steps = out.of("plan")[0]["steps"]
    by_system = {s["systemId"]: s["signal"] for s in steps}
    assert by_system[9] == "health" and by_system[7] == "health"
    assert all(s["signal"] == "logs" for s in steps if s["systemId"] in (1, 2, 3))
    read = {r.query for a in adapters for r in a.requests if r.operation.value == "search_logs"}
    assert not any(
        "q-orders-db" in (q or "") or "q-kafka" in (q or "") for q in read
    )  # no log search on them


async def test_a_database_with_no_dashboard_is_not_applicable_costs_no_read_and_no_model_call() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health"), (7, "health")]
    )
    out, adapters, fake = await run(
        "what happened to order ORD-F58611", model, tools, healthy_recordings(tools)
    )
    for name in ("Orders DB", "Kafka Order Events"):
        row = out.row(name)
        assert row["status"] == "not_applicable" and row["confidence"] == "unknown"
        assert (
            row["summary"]
            == NOT_APPLICABLE_SUMMARY
            == "No logs for this system. Attach a system dashboard to see its health."
        )
        assert not row.get("checkError")
    reads = [r for a in adapters for r in a.requests]
    assert out.hub.reads == len(reads) == 3  # the three applications only
    assert {c[1].split(":")[0] for c in fake.calls} == {"focus", "plan", "answer"}


async def test_a_database_with_a_dashboard_is_judged_from_it() -> None:
    tools = tools_with_infrastructure()
    tools["get_system_context"]["responses"]["9"] = {
        "version": "flowark/v1", "runId": "x", "systemId": 9, "name": "Orders DB", "type": "database", "boundary": "internal",
        "fields": [], "dashboards": [{"name": "Orders DB", "tool": "Grafana", "ref": "db-uid", "url": "https://g/d/db-uid"}],
    }  # fmt: skip
    recordings = healthy_recordings(tools) + [
        {"tool": "Grafana", "operation": "get_dashboard", "query": "db-uid",
         "result": [{"panel": "Connections", "query": "timeseries conns", "threshold": 100.0}]},
        {"tool": "Grafana", "operation": "run_panel_query", "query": "timeseries conns",
         "result": [{"interval": 60000, "conns": [20, 40, 60, 80]}]},
    ]  # fmt: skip
    model = model_script(answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health")])
    out, _, _ = await run(
        "what happened to order ORD-F58611", model, tools, recordings,
        caps={"Splunk": ["search_logs"], "Grafana": ["get_dashboard", "run_panel_query"]},
    )  # fmt: skip
    row = out.row("Orders DB")
    assert row["status"] == "ok", row
    assert row["evidence"][0].startswith("1 panel")


async def test_a_database_dashboard_over_its_threshold_makes_the_answer_a_failure() -> None:
    tools = tools_with_infrastructure()
    tools["get_system_context"]["responses"]["9"] = {
        "version": "flowark/v1", "runId": "x", "systemId": 9, "name": "Orders DB", "type": "database", "boundary": "internal",
        "fields": [], "dashboards": [{"name": "Orders DB", "tool": "Grafana", "ref": "db-uid", "url": "https://g/d/db-uid"}],
    }  # fmt: skip
    recordings = healthy_recordings(tools) + [
        {"tool": "Grafana", "operation": "get_dashboard", "query": "db-uid",
         "result": [{"panel": "Connections", "query": "timeseries conns", "threshold": 100.0}]},
        {"tool": "Grafana", "operation": "run_panel_query", "query": "timeseries conns",
         "result": [{"interval": 60000, "conns": [90, 120, 150, 200]}]},
    ]  # fmt: skip
    answer = {"headline": "Orders DB is out of connections", "cause": "Connections are above the panel threshold.",
              "impact": "New orders may be refused.", "causeConfidence": "confirmed"}  # fmt: skip
    model = model_script(answer=answer, steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health")])
    out, _, _ = await run(
        "what happened to order ORD-F58611", model, tools, recordings,
        caps={"Splunk": ["search_logs"], "Grafana": ["get_dashboard", "run_panel_query"]},
    )  # fmt: skip
    assert out.row("Orders DB")["status"] == "affected"
    assert out.answer["verdict"] == "failed" and "Orders DB" in out.answer["headline"]
    assert out.answer["cause"]


# --- verdict and wording ------------------------------------------------------------------------------------------


async def test_a_healthy_order_is_a_success_without_cause_or_impact_and_unread_systems_are_neutral() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health"), (7, "health")]
    )
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    answer = out.answer
    assert answer["verdict"] == "success"
    assert answer["headline"].startswith("Success:") and len(answer["headline"]) <= 120
    assert "cause" not in answer and "impact" not in answer and "causeConfidence" not in answer
    assert NEUTRAL in answer["assumptions"]
    # the model's own lines about the unread systems are dropped: they are never described as a problem
    assert not any("Orders DB" in line or "Kafka" in line for line in answer["followUps"])
    assert not any("could not" in line or "unknown" in line for line in answer["assumptions"])
    assert [r["status"] for r in answer["systems"] if r["systemName"] in ("Orders DB", "Kafka Order Events")] == [
        "not_applicable", "not_applicable"
    ]  # fmt: skip


async def test_unread_systems_are_not_counted_as_systems_that_could_not_be_checked() -> None:
    tools = tools_with_infrastructure()
    model = model_script(answer={"headline": "No failure found; 2 of 5 systems could not be checked."},
                         steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health"), (7, "health")])  # fmt: skip
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    assert "could not be checked" not in out.answer["headline"]
    assert out.answer["verdict"] == "success"


async def test_a_headline_that_contradicts_the_verdict_is_replaced_by_one_built_in_code() -> None:
    tools = tools_with_infrastructure()
    wrong = {
        "headline": "Order ORD-F58611 failed at Payment API",
        "cause": "Timeout.",
        "impact": "Not charged.",
    }
    model = model_script(answer=wrong, steps=[(1, "logs"), (2, "logs"), (3, "logs")])
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    assert out.answer["verdict"] == "success"
    assert out.answer["headline"].startswith("Success: no system with logs shows an error")
    assert "cause" not in out.answer


async def test_a_success_headline_that_says_no_errors_is_kept() -> None:
    tools = tools_with_infrastructure()
    ok = {"headline": "Success: the order went through and no system shows any error or failure."}
    model = model_script(answer=ok, steps=[(1, "logs"), (2, "logs"), (3, "logs")])
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    assert out.answer["headline"] == ok["headline"]


async def test_a_failure_gets_cause_and_impact_and_names_the_failing_system() -> None:
    spec = load_case(EVALS / "cases" / "order-failed-at-payment.json")
    tools = base_tools()
    tools.update(copy.deepcopy(spec.get("tools", {})))
    model = copy.deepcopy(spec["model"])
    out, _, _ = await run(spec["question"], model, tools, spec["recordings"], caps=spec["connectors"])
    assert out.answer["verdict"] == "failed"
    assert "Payment API" in out.answer["headline"] and out.answer["cause"] and out.answer["impact"]


async def test_when_no_application_has_evidence_the_verdict_is_unclear() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer={"headline": "Everything is fine"}, steps=[(1, "logs"), (2, "logs"), (3, "logs")]
    )
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, [])
    assert out.answer["verdict"] == "unclear"
    assert out.answer["headline"].startswith("Could not be confirmed")
    assert "cause" not in out.answer or out.answer["cause"] is None


async def test_the_zero_rows_note_counts_applications_only() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs"), (9, "health"), (7, "health")]
    )
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    assert not any("returned no log lines" in a for a in out.answer["assumptions"])


# --- the identifier kind ------------------------------------------------------------------------------------------


def queries_calls(out: Any) -> list[dict[str, Any]]:
    return [c for c in getattr(out, "tool_requests", [])]


async def test_an_order_number_is_searched_as_typed_and_the_scope_says_so() -> None:
    tools = tools_with_infrastructure()
    model = model_script(answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs")])
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, healthy_recordings(tools))
    assert out.answer["scope"]["identifierRole"] == "any"
    assert out.queries_requests[0]["identifierRole"] == "any"


async def test_a_correlation_id_is_searched_as_typed_too() -> None:
    tools = tools_with_infrastructure()
    focus = {"identifier": "gen-134521-5-order", "workflowId": 1, "summary": "a request"}
    model = model_script(answer=SUCCESS_ANSWER, steps=[(1, "logs"), (2, "logs"), (3, "logs")], focus=focus)
    out, _, _ = await run("what happened to gen-134521-5-order", model, tools, healthy_recordings(tools))
    assert out.answer["scope"]["identifierRole"] == "any"
    assert out.queries_requests[0]["identifierRole"] == "any"
