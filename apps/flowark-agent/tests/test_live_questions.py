"""The live question runner (evals/run_live_questions.py): the catalog loads and the helpers work on canned events.
Nothing here calls an API."""

from __future__ import annotations

import json
from typing import Any

import httpx

from evals.run_live_questions import (
    DEFAULT_IDS,
    ask_one,
    check_expectations,
    format_block,
    format_table,
    investigation_body,
    load_questions,
    order_ids,
    parity,
    parse_sse,
    render,
    selected,
    without_traces,
)

GROUPS = set("ABCDEFGH")


def test_the_catalog_loads_with_unique_ids_and_the_fields_each_question_needs() -> None:
    questions = load_questions()
    ids = [q["id"] for q in questions]
    assert len(ids) == len(set(ids)) > 30
    for q in questions:
        assert q["group"] in GROUPS and q["id"].startswith(q["group"])
        assert q.get("text") and isinstance(q.get("expect", {}), dict)
    assert {"A1", "A2", "A3", "A5", "B2", "D1", "E1", "F1", "H6"} <= set(ids)


def test_every_placeholder_in_the_catalog_has_a_default_id() -> None:
    import re

    found = {m for q in load_questions() for m in re.findall(r"\{(\w+)\}", q["text"])}
    assert found <= set(DEFAULT_IDS)
    assert {"success_order", "failed_order", "stock_order", "correlation_id"} <= found


def test_order_ids_take_overrides_from_the_environment_text() -> None:
    ids = order_ids("success_order=ORD-1, correlation_id=gen-9 ,bogus,=x,y=")
    assert ids["success_order"] == "ORD-1" and ids["correlation_id"] == "gen-9"
    assert ids["failed_order"] == DEFAULT_IDS["failed_order"]
    assert order_ids("")["stock_order"] == DEFAULT_IDS["stock_order"]


def test_render_fills_placeholders_and_leaves_unknown_ones_and_generates_the_long_question() -> None:
    ids = order_ids("")
    assert (
        render({"text": "What happened to order {success_order}?"}, ids)
        == "What happened to order ORD-F58611?"
    )
    assert render({"text": "x {nope}"}, ids) == "x {nope}"
    assert len(render({"generate": "long", "text": "x"}, ids)) > 2000


def test_selected_filters_by_id_case_insensitively() -> None:
    questions = load_questions()
    assert [q["id"] for q in selected(questions, "a1, d1")] == ["A1", "D1"]
    assert len(selected(questions, None)) == len(questions)


def test_parse_sse_reads_the_data_line_of_each_block() -> None:
    body = 'event: plan\ndata: {"type":"plan","data":{"a":1}}\n\nevent: x\ndata: not json\n\ndata: {"type":"answer","data":{}}\n\n'
    assert [e["type"] for e in parse_sse(body)] == ["plan", "answer"]


def test_the_investigation_request_follows_the_scope_of_the_answer() -> None:
    scope = {
        "identifier": "ORD-1",
        "identifierRole": "any",
        "workflowId": 2,
        "environmentId": 5,
        "window": {"from": "a", "to": "b"},
    }
    assert investigation_body(scope, 9) == {
        "environmentId": 5,
        "timeFrom": "a",
        "timeTo": "b",
        "identifier": "ORD-1",
        "searchAnywhere": True,
        "workflowId": 2,
    }
    typed = {**scope, "identifierRole": "correlation_id"}
    body = investigation_body(typed, 9)
    assert body is not None and body["identifierRole"] == "correlation_id" and "searchAnywhere" not in body
    assert investigation_body({"environmentId": 5}, 9) is None
    assert investigation_body(None, 9) is None


def test_parity_lists_rows_without_a_manual_search_system_and_the_other_way_round() -> None:
    answer = {"systems": [{"systemName": "A"}, {"systemName": "B"}, {"systemName": "C"}]}
    investigation = {
        "links": [{"systemName": "A"}, {"systemName": "A"}, {"systemName": "D"}],
        "healthRows": [{"systemName": "B"}],
        "aggregatedLink": {"url": "x"},
    }
    p = parity(answer, investigation)
    assert (p.agent_only, p.manual_only, p.links, p.ok) == (["C"], ["D"], 4, False)
    same = parity({"systems": [{"systemName": "A"}]}, {"links": [{"systemName": "A"}]})
    assert same.ok and same.manual_systems == ["A"]


def answer(verdict: str = "failed", **rows: dict[str, Any]) -> dict[str, Any]:
    return {
        "verdict": verdict,
        "headline": "Failed at Fulfillment Worker: quantity 25",
        "systems": [
            {"systemName": n, "status": r["status"], "summary": r.get("summary", "one line")}
            for n, r in rows.items()
        ],
    }


def test_expectations_pass_on_a_matching_answer() -> None:
    a = answer(
        "failed", **{"Fulfillment Worker": {"status": "failed"}, "Kafka": {"status": "not_applicable"}}
    )
    expect = {
        "verdict": "failed",
        "statuses": {"Fulfillment Worker": "failed"},
        "forbidden": {"kafka": ["unknown"]},
        "headlineContains": "Fulfillment",
    }
    assert check_expectations(expect, a, [{"type": "answer"}]) == []


def test_expectations_name_every_difference() -> None:
    a = answer(
        "success",
        **{"Order Gateway": {"status": "unknown", "summary": "x" * 111}, "Kafka": {"status": "unknown"}},
    )
    a["headline"] = " "
    expect = {
        "verdict": "failed",
        "statuses": {"Order Gateway": "ok", "Missing": "ok"},
        "forbidden": {"kafka": ["unknown"]},
        "answerLacks": ["one line"],
    }
    bad = check_expectations(expect, a, [{"type": "answer"}])
    assert "the headline is empty" in bad
    assert "verdict 'success', expected 'failed'" in bad
    assert "Order Gateway is unknown, expected ok" in bad
    assert "no row for Missing" in bad
    assert "Kafka is unknown" in bad
    assert any("not one short line (111 characters)" in b for b in bad)
    assert "the answer contains 'one line'" in bad


def test_expectations_cover_clarification_fallback_and_http_status() -> None:
    clarify = [{"type": "clarify", "data": {}}]
    assert check_expectations({"clarify": True}, None, clarify) == []
    assert check_expectations({"clarify": False}, None, clarify) == ["clarify not expected"]
    assert check_expectations({}, None, clarify) == []
    fallback = [{"type": "fallback", "data": {"reason": "ai_disabled"}}]
    assert check_expectations({}, None, fallback) == ["no answer (ai_disabled)"]
    assert check_expectations({"httpStatus": 400}, None, [], http=400) == []
    assert check_expectations({"httpStatus": 400}, None, [], http=200) == ["HTTP 200, expected 400"]


def test_blocks_and_the_table_show_what_came_back() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/ask"):
            events = [
                {
                    "type": "answer",
                    "data": {
                        **answer(
                            "failed",
                            **{
                                "Fulfillment Worker": {
                                    "status": "failed",
                                    "summary": "Fulfillment Worker: 3 error lines",
                                }
                            },
                        ),
                        "scope": {"workflowId": 1, "environmentId": 5, "window": {"from": "a", "to": "b"}},
                    },
                },
                {
                    "type": "usage",
                    "data": {
                        "total": {"input": 100, "output": 20},
                        "reads": 4,
                        "agents": [{"agent": "orchestrator"}],
                    },
                },
            ]
            text = "".join(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n" for e in events)
            return httpx.Response(200, text=text)
        return httpx.Response(200, json={"links": [{"systemName": "Fulfillment Worker"}]})

    client = httpx.Client(transport=httpx.MockTransport(handler))
    result = ask_one(
        client,
        "http://api",
        "11",
        5,
        24,
        {
            "id": "A3",
            "group": "A",
            "text": "What happened to order {failed_order}?",
            "expect": {"verdict": "failed"},
        },
        order_ids(""),
    )
    assert result.passed and result.parity is not None and result.parity.ok
    block = format_block(result)
    assert "=== A3 [A] What happened to order ORD-5ACEE4?" in block
    assert (
        "tokens: 100 in / 20 out | reads: 4" in block
        and "parity: OK" in block
        and "expectations: PASS" in block
    )
    table = format_table([result])
    assert "A3" in table and "PASS" in table and "1 of 1 questions met their expectations" in table


def test_a_clarification_stops_the_stream_and_an_http_error_is_an_error_unless_expected() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if "long" in request.headers.get("x-case", ""):
            return httpx.Response(400, text="too long")
        body = json.dumps(
            {"type": "clarify", "data": {"question": "Which?", "options": [{"id": "a", "label": "A"}]}}
        )
        return httpx.Response(200, text=f"event: clarify\ndata: {body}\n\n")

    client = httpx.Client(transport=httpx.MockTransport(handler))
    result = ask_one(
        client,
        "http://api",
        "1",
        1,
        1,
        {"id": "G1", "group": "G", "text": "Are my platforms OK?", "expect": {"clarify": True}},
        {},
    )
    assert result.passed and result.clarify is not None
    assert "CLARIFY 1/1: Which? ['A']" in format_block(result)

    def too_long(request: httpx.Request) -> httpx.Response:
        return httpx.Response(400, text="too long")

    bad = httpx.Client(transport=httpx.MockTransport(too_long))
    expected = ask_one(
        bad,
        "http://api",
        "1",
        1,
        1,
        {"id": "H6", "group": "H", "text": "x", "expect": {"httpStatus": 400}},
        {},
    )
    unexpected = ask_one(bad, "http://api", "1", 1, 1, {"id": "H1", "group": "H", "text": "x"}, {})
    assert expected.passed and not unexpected.passed and unexpected.error == "too long"


def test_scripted_answers_are_posted_to_the_clarification_endpoint_and_the_stream_goes_on() -> None:
    posted: list[dict] = []
    sent: list[str] = []

    def clarify(index: int) -> str:
        data = {
            "question": f"Q{index}?",
            "options": [{"id": f"o{index}", "label": "A"}, {"id": "p", "label": "B"}],
            "index": index,
            "max": 4,
        }
        return "data: " + json.dumps({"type": "clarify", "runId": "r1", "data": data}) + "\n\n"

    answer = {"type": "answer", "data": {"headline": "ok", "systems": [], "verdict": "unclear"}}

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/clarification"):
            posted.append(json.loads(request.content))
            return httpx.Response(202, json={})
        if request.url.path.endswith("/ask"):
            sent.append("ask")
            return httpx.Response(200, text=clarify(1) + clarify(2) + "data: " + json.dumps(answer) + "\n\n")
        return httpx.Response(404)

    client = httpx.Client(transport=httpx.MockTransport(handler))
    result = ask_one(
        client,
        "http://api",
        "1",
        1,
        1,
        {
            "id": "G4",
            "group": "G",
            "text": "Are settlements slow?",
            "answers": ["first", "text:the payment one"],
            "expect": {"clarify": True, "clarifications": 2},
        },
        {},
    )
    assert result.passed, result.failures
    assert posted == [
        {"version": "flowark/v1", "runId": "r1", "optionId": "o1"},
        {"version": "flowark/v1", "runId": "r1", "optionId": "other", "text": "the payment one"},
    ]
    assert result.answer is not None and len(result.clarifications) == 2


def test_the_new_expectations_count_rows_reads_and_check_wording() -> None:
    answer = {
        "headline": "Slowest: Product API",
        "systems": [
            {
                "systemName": "Product API",
                "status": "ok",
                "summary": "Product API: p95 210 ms (health checks excluded)",
            }
        ],
    }
    events = [{"type": "usage", "data": {"reads": 2}}]
    ok = {
        "minRows": 1,
        "exactRows": 1,
        "minReads": 2,
        "summaryContains": "health checks excluded",
        "rowsLack": "no requests in the window",
        "headlineNotContains": "No slowness",
    }
    assert check_expectations(ok, answer, events) == []
    bad = {
        "minRows": 2,
        "exactRows": 2,
        "minReads": 3,
        "summaryContains": "nope",
        "rowsLack": "p95",
        "headlineNotContains": "slowest",
    }
    assert len(check_expectations(bad, answer, events)) == 6


def test_an_id_alone_has_only_an_aggregated_link_in_manual_search_so_rows_are_not_compared() -> None:
    """Manual search mode B has one aggregated link and no per-system table; the agent's rows come from the aggregated lines."""
    p = parity({"systems": [{"systemName": "A"}, {"systemName": "B"}]}, {"aggregatedLink": {"url": "x"}})
    assert p.ok and p.links == 1


def test_questions_that_need_traces_expect_not_checked_when_the_vendor_has_none() -> None:
    questions = [
        {
            "id": "B3",
            "needs": "traces",
            "expect": {"summaryContains": "x"},
            "expectWithoutTraces": {"verdict": "unclear"},
        },
        {"id": "A1", "expect": {"verdict": "success"}},
    ]
    out = without_traces(questions)
    assert out[0]["expect"] == {"verdict": "unclear"}
    assert out[1]["expect"] == {"verdict": "success"}


def test_a_minimum_number_of_clarifying_questions_can_be_expected() -> None:
    one = [{"type": "clarify", "data": {}}]
    answer = {"headline": "Could not be confirmed", "rows": []}
    assert check_expectations({"minClarifications": 1}, answer, one) == []
    assert check_expectations({"minClarifications": 2}, answer, one) != []
