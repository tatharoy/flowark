"""Turning a query into a prompt, trying it, and running a saved one. No Dynatrace, no model: fakes only."""

from __future__ import annotations

import json
from typing import Any

from fastapi.testclient import TestClient

from flowark_agent.adapters import AdapterRegistry, FakeAdapter
from flowark_agent.app import create_app
from flowark_agent.config import Settings
from flowark_agent.harness import WINDOW, connectors, run_offline, run_request
from flowark_agent.llm import FakeModel, NoModel
from flowark_agent.queries import convert_blanks, fill_problem, query_blanks, query_problem, stages
from flowark_agent.runs import RunManager

SYSTEMS = [
    {"name": "Order Gateway", "serviceName": "order-gateway"},
    {"name": "Product API", "serviceName": "product-api"},
]
SIMPLE = 'fetch logs\n| filter service.name == "product-api" and loglevel == "ERROR"\n| summarize count(), by:{exception.type}'
JOINED = (
    'fetch logs\n| filter service.name == "order-gateway" and loglevel == "INFO"\n'
    '| lookup [fetch logs | filter service.name == "product-api"], sourceField:correlationId, lookupField:correlationId, prefix:"other."\n'
    "| filter isNull(other.correlationId)\n| summarize count(), by:{endpoint}"
)


def blanks(query: str, **kwargs: Any) -> Any:
    return convert_blanks(query, SYSTEMS, kwargs.get("choices") or {})


def test_a_known_service_becomes_system_and_the_grouping_braces_stay() -> None:
    out = blanks(SIMPLE)
    assert 'service.name == "{system}"' in out.query
    assert "by:{exception.type}" in out.query
    assert 'loglevel == "ERROR"' in out.query
    assert [(v["value"], v["choice"]) for v in out.values] == [("product-api", "system"), ("ERROR", "fixed")]
    assert query_blanks('by:{system} | filter a == "{id}"') == ["id"]


def test_joined_queries_get_two_systems_and_the_same_value_is_one_blank() -> None:
    out = blanks(JOINED + '\n| filter service.name == "order-gateway"')
    assert out.query.count('"{system}"') == 2
    assert '"{system2}"' in out.query
    kept = blanks(JOINED, choices={"product-api": "fixed"})
    assert '"{system2}"' not in kept.query and '"product-api"' in kept.query


def test_ids_correlation_ids_and_one_id_only() -> None:
    out = blanks(
        'fetch logs | filter correlationId == "abc" and order_id == "O-1" and level != "x" and n == 5'
    )
    assert '"{correlationId}"' in out.query and '"O-1"' in out.query
    by_value = {v["value"]: v for v in out.values}
    assert by_value["O-1"]["choice"] == "fixed"
    assert by_value["x"]["options"] == ["fixed"]
    assert by_value["5"]["options"] == ["fixed"]
    assert '"{id}"' in blanks('fetch logs | filter order_id == "O-1"').query


def test_an_unknown_service_stays_fixed_and_the_screen_says_so() -> None:
    out = blanks('fetch logs | filter service.name == "mystery"')
    assert '"mystery"' in out.query
    assert any("mystery" in n for n in out.notes)
    assert out.values[0]["options"] == ["id", "correlationId", "fixed"]


def test_a_comparison_inside_a_string_or_a_comment_is_not_a_value() -> None:
    out = blanks('fetch logs // service.name == "product-api"\n| filter content == "a \\"b == c\\""')
    assert [v["field"] for v in out.values] == ["content"]


def test_own_time_is_noted() -> None:
    assert any("time" in n for n in blanks("fetch logs, from:now()-2h | limit 1").notes)


def test_only_reads_and_pipes_inside_brackets_are_not_steps() -> None:
    assert query_problem("fetch logs") is None
    assert query_problem("  timeseries avg(x)") is None
    assert query_problem("delete logs") is not None
    assert query_problem("fetchx logs") is not None
    assert query_problem("fetch logs | " + "x" * 8000) is not None
    assert len(stages(JOINED)) == 5
    assert fill_problem('fetch logs | filter a == "{system}"') is not None
    assert fill_problem("fetch logs | summarize count(), by:{system}") is None


# --- endpoints --------------------------------------------------------------------------------------------------

CONNECTOR = connectors(("Dynatrace", ["run_panel_query"]))[0]


def client(adapter: FakeAdapter, model: Any) -> TestClient:
    registry = AdapterRegistry()
    registry.register(adapter)
    manager = RunManager(Settings(), model_factory=lambda _: model, registry_factory=lambda: registry)
    return TestClient(create_app(Settings(), manager))


def convert_body(query: str = SIMPLE, **extra: Any) -> dict[str, Any]:
    return {
        "version": "flowark/v1",
        "tool": "Dynatrace",
        "query": query,
        "connector": CONNECTOR,
        "window": WINDOW,
        "systems": SYSTEMS,
        **extra,
    }


def good_words() -> str:
    return json.dumps(
        {"name": "Common errors", "text": "Which errors does {system} log?", "steps": ["Reads logs"]}
    )


def test_convert_runs_the_query_once_and_never_shows_rows_to_the_model() -> None:
    adapter = FakeAdapter("Dynatrace", {"run_panel_query": [[{"content": "SECRET-ROW"}]]})
    model = FakeModel({"convert": [good_words()]})
    body = client(adapter, model).post("/v1/queries/convert", json=convert_body()).json()
    assert body["text"] == "Which errors does {system} log?"
    assert body["name"] == "Common errors"
    assert body["source"] == SIMPLE
    assert '"{system}"' in body["query"]
    assert len(adapter.requests) == 1
    assert adapter.requests[0].query == SIMPLE  # the pasted query, as it is
    assert "SECRET-ROW" not in model.calls[0][3]


def test_words_without_the_blanks_are_retried_then_made_in_code() -> None:
    adapter = FakeAdapter("Dynatrace", {})
    model = FakeModel({"convert": [json.dumps({"name": "x", "text": "No blank here", "steps": ["a"]})]})
    body = client(adapter, model).post("/v1/queries/convert", json=convert_body()).json()
    assert len(model.calls) == 2
    assert "{system}" in body["text"] and "{system2}" not in body["text"]
    assert body["steps"][0] == "Reads logs"


def test_no_model_still_converts_with_code_words_and_says_so() -> None:
    body = (
        client(FakeAdapter("Dynatrace", {}), NoModel())
        .post("/v1/queries/convert", json=convert_body(JOINED))
        .json()
    )
    assert "{system}" in body["text"] and "{system2}" in body["text"]
    assert any("AI" in n for n in body["notes"])


def test_every_fallback_keeps_exactly_the_blanks() -> None:
    odd = [
        'fetch logs | filter service.name == "order-gateway" and service.name == "product-api"',
        'fetch logs | filter service.name == "mystery" and error == "x" and service.name == "product-api"',
        'fetch logs | filter service.name == "product-api" and errorCount == 1 and trace_id == "t"',
        'timeseries avg(duration), filter: {service.name == "product-api"}',
    ]
    for query in odd:
        body = (
            client(FakeAdapter("Dynatrace", {}), NoModel())
            .post("/v1/queries/convert", json=convert_body(query))
            .json()
        )
        import re

        assert set(re.findall(r"\{(\w+)\}", body["text"])) == set(query_blanks(body["query"])), query


def test_a_tool_error_and_a_non_query_answer_with_a_sentence() -> None:
    adapter = FakeAdapter(
        "Dynatrace", {"run_panel_query": [{"error": "other", "message": "Dynatrace: unknown field"}]}
    )
    model = FakeModel({"convert": [good_words()]})
    api = client(adapter, model)
    assert api.post("/v1/queries/convert", json=convert_body()).json() == {
        "error": "Dynatrace: unknown field"
    }
    assert (
        "fetch or timeseries"
        in api.post("/v1/queries/convert", json=convert_body("delete x")).json()["error"]
    )
    assert model.calls == []


def test_test_endpoint_counts_rows_only() -> None:
    adapter = FakeAdapter("Dynatrace", {"run_panel_query": [{"rows": [{"a": 1}, {"a": 2}], "count": 3}]})
    body = {
        "version": "flowark/v1",
        "tool": "Dynatrace",
        "query": "fetch logs",
        "connector": CONNECTOR,
        "window": WINDOW,
    }
    out = client(adapter, NoModel()).post("/v1/queries/test", json=body).json()
    assert out["rows"] == 3 and set(out) == {"rows", "durationMs"}


def test_a_connection_without_the_panel_read_says_what_to_tick() -> None:
    body = {
        "version": "flowark/v1",
        "tool": "Dynatrace",
        "query": "fetch logs",
        "window": WINDOW,
        "connector": connectors(("Dynatrace", ["search_logs"]))[0],
    }
    out = client(FakeAdapter("Dynatrace", {}), NoModel()).post("/v1/queries/test", json=body).json()
    assert "Run a dashboard panel query" in out["error"]


# --- running a saved query --------------------------------------------------------------------------------------

SAVED = {
    "promptKey": "common-errors",
    "name": "Most common errors",
    "tool": "Dynatrace",
    "query": SIMPLE,
    "systemId": 2,
    "systemName": "Product API",
}


async def run_saved(adapter: FakeAdapter, model: Any, saved: dict[str, Any], **extra: Any) -> Any:
    request = run_request(
        "Which errors does Product API log most?", connectors=[CONNECTOR], savedQuery=saved, **extra
    )
    return await run_offline(request=request, tool_responses={}, model=model, adapters=[adapter])


async def test_a_saved_query_runs_as_it_is_and_the_model_writes_the_answer_from_masked_rows() -> None:
    rows = [{"exception.type": "Timeout", "count()": 14, "user": "a@b.com"}] * 60
    adapter = FakeAdapter("Dynatrace", {"run_panel_query": [{"rows": rows, "count": 60}]})
    model = FakeModel(
        {
            "saved_query": [
                json.dumps({"headline": "Mostly timeouts", "summary": "Product API: mostly timeouts."})
            ]
        }
    )
    out = await run_saved(adapter, model, SAVED)
    assert adapter.requests[0].query == SIMPLE and adapter.requests[0].maxRows == 50
    prompt = model.calls[0][3]
    assert "a@b.com" not in prompt and prompt.count('"Timeout"') == 50
    answer = out.answer
    assert answer["verdict"] == "info" and answer["headline"] == "Mostly timeouts"
    finding = answer["systems"][0]
    assert finding["status"] == "info" and finding["systemId"] == 2
    assert finding["run"] == {
        "promptKey": "common-errors",
        "query": SIMPLE,
        "rows": 60,
        "durationMs": finding["run"]["durationMs"],
    }
    assert finding["summary"] == "Product API: mostly timeouts."
    assert any("50" in a for a in answer["assumptions"])
    assert out.of("usage")[0]["reads"] == 1
    assert [e["type"] for e in out.events].count("system_result") == 1


async def test_a_tool_error_makes_up_nothing() -> None:
    adapter = FakeAdapter(
        "Dynatrace",
        {"run_panel_query": [{"error": "other", "message": "Dynatrace: exception.typ does not exist"}]},
    )
    model = FakeModel({})
    out = await run_saved(adapter, model, SAVED)
    finding = out.answer["systems"][0]
    assert (
        finding["status"] == "unknown"
        and finding["run"]["error"] == "Dynatrace: exception.typ does not exist"
    )
    assert out.answer["verdict"] == "unclear" and model.calls == []
    assert "exception.typ" in finding["summary"]


async def test_a_problem_reads_nothing_and_answers_with_it() -> None:
    adapter = FakeAdapter("Dynatrace", {})
    saved = {
        "promptKey": "k",
        "name": "n",
        "problem": "Payment API has no service name in Attributes & Tools.",
    }
    out = await run_saved(adapter, FakeModel({}), saved)
    assert adapter.requests == [] and out.of("usage")[0]["reads"] == 0
    assert out.answer["headline"] == saved["problem"]
    assert out.answer["systems"][0]["run"]["error"] == saved["problem"]
    assert out.answer["systems"][0]["systemId"] == 0


async def test_no_rows_and_no_model() -> None:
    out = await run_saved(FakeAdapter("Dynatrace", {}), FakeModel({}), SAVED)
    assert "no rows" in out.answer["systems"][0]["summary"].lower()
    adapter = FakeAdapter("Dynatrace", {"run_panel_query": [[{"a": 1}]]})
    out = await run_saved(adapter, NoModel(), SAVED)
    assert "1 row" in out.answer["systems"][0]["summary"]
    assert out.answer["verdict"] == "info"


async def test_a_long_summary_is_cut_and_a_non_read_is_refused() -> None:
    adapter = FakeAdapter("Dynatrace", {"run_panel_query": [[{"a": 1}]]})
    model = FakeModel({"saved_query": [json.dumps({"headline": "h" * 500, "summary": "s" * 900})]})
    out = await run_saved(adapter, model, SAVED)
    assert len(out.answer["headline"]) <= 120 and len(out.answer["systems"][0]["summary"]) <= 240
    refused = await run_saved(FakeAdapter("Dynatrace", {}), FakeModel({}), {**SAVED, "query": "delete x"})
    assert refused.answer["systems"][0]["run"]["error"]
