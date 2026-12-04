"""Follow the chain (docs/design/ai-agents.md 4c): search as typed, then follow the correlation id the first lines carry."""

from __future__ import annotations

import copy
from typing import Any

from tests.test_m2e import SUCCESS_ANSWER, model_script, run, tools_with_infrastructure

FOLLOWED = "Followed correlation id ui-zfsjp8yt found in Order API's logs."


def with_second_queries(tools: dict[str, Any]) -> tuple[dict[str, Any], dict[int, str]]:
    """get_queries answers twice: as typed, then for the correlation id (other query texts, so the reads can be told apart)."""
    second = copy.deepcopy(tools["get_queries"])
    changed: dict[int, str] = {}
    for entry in second["systems"]:
        for q in entry["queries"]:
            q["query"] = q["query"] + " corr=ui-zfsjp8yt"
        changed[entry["systemId"]] = entry["queries"][0]["query"]
    tools["get_queries"] = [tools["get_queries"], second]
    return tools, changed


def first_queries(tools: dict[str, Any]) -> dict[int, dict[str, Any]]:
    return {e["systemId"]: e["queries"][0] for e in tools["get_queries"][0]["systems"]}


def lines(query: dict[str, Any], rows: list[dict[str, Any]]) -> dict[str, Any]:
    return {"tool": query["tool"], "operation": "search_logs", "query": query["query"], "result": rows}


STEPS = [(1, "logs"), (2, "logs"), (3, "logs")]


async def test_a_system_with_nothing_for_the_typed_id_is_searched_with_the_followed_correlation_id() -> None:
    tools, second = with_second_queries(tools_with_infrastructure())
    q = first_queries(tools)
    recordings = [
        lines(q[1], [{"message": "Placing order ORD-F58611, HTTP 201", "correlationId": "ui-zfsjp8yt"}]),
        lines(q[3], [{"message": "scored ORD-F58611, HTTP 200"}]),
        {"tool": "Splunk", "operation": "search_logs", "query": second[2],
         "result": [{"message": "payment authorised, HTTP 201"}]},
    ]  # fmt: skip
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS)
    out, adapters, _ = await run("what happened to order ORD-F58611", model, tools, recordings)
    assert [r["identifierRole"] for r in out.queries_requests] == ["any", "correlation_id"]
    assert out.queries_requests[1]["identifier"] == "ui-zfsjp8yt"
    assert out.hub.reads == 4  # three as typed, one for the system that found nothing
    assert out.row("Payment API")["status"] == "ok"
    assert out.row("Payment API")["evidence"][0].startswith("1 log line")
    scope = out.answer["scope"]
    assert scope["identifier"] == "ORD-F58611" and scope["identifierRole"] == "any"
    assert scope["correlationId"] == "ui-zfsjp8yt"
    assert FOLLOWED in out.answer["assumptions"]
    assert out.answer["verdict"] == "success"
    ran = [r.query for a in adapters for r in a.requests]
    assert (
        second[2] in ran and second[1] not in ran and second[3] not in ran
    )  # only the empty system was searched again


async def test_exactly_one_follow_happens_even_when_it_finds_nothing() -> None:
    tools, _ = with_second_queries(tools_with_infrastructure())
    q = first_queries(tools)
    recordings = [
        lines(q[1], [{"message": "Placing order ORD-F58611, HTTP 201", "correlationId": "ui-zfsjp8yt"}])
    ]
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS)
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, recordings)
    assert len(out.queries_requests) == 2  # as typed, then one follow: never a third
    assert out.hub.reads == 5  # three as typed, two for the systems that found nothing
    assert out.answer["scope"]["correlationId"] == "ui-zfsjp8yt"


async def test_nothing_is_followed_when_every_application_found_lines() -> None:
    tools, _ = with_second_queries(tools_with_infrastructure())
    q = first_queries(tools)
    recordings = [
        lines(q[i], [{"message": "ok HTTP 201", "correlationId": "ui-zfsjp8yt"}]) for i in (1, 2, 3)
    ]
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS)
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, recordings)
    assert len(out.queries_requests) == 1 and out.hub.reads == 3
    assert "correlationId" not in out.answer["scope"]
    assert not any("Followed" in a for a in out.answer["assumptions"])


async def test_nothing_is_followed_when_no_line_carries_a_correlation_id() -> None:
    tools, _ = with_second_queries(tools_with_infrastructure())
    q = first_queries(tools)
    recordings = [lines(q[1], [{"message": "Placing order ORD-F58611, HTTP 201", "requestId": "req-123456"}])]
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS)
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, recordings)
    assert len(out.queries_requests) == 1 and out.hub.reads == 3
    assert not any("Followed" in a for a in out.answer["assumptions"])


async def test_the_typed_id_itself_is_never_followed() -> None:
    tools, _ = with_second_queries(tools_with_infrastructure())
    q = first_queries(tools)
    recordings = [lines(q[1], [{"message": "handled, HTTP 201", "correlationId": "gen-134521-5-order"}])]
    focus = {"identifier": "gen-134521-5-order", "workflowId": 1, "summary": "a request"}
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS, focus=focus)
    out, _, _ = await run("what happened to gen-134521-5-order", model, tools, recordings)
    assert len(out.queries_requests) == 1


async def test_when_nothing_is_found_anywhere_the_headline_says_what_was_searched() -> None:
    tools, _ = with_second_queries(tools_with_infrastructure())
    model = model_script(answer={"headline": "Something happened"}, steps=STEPS)
    out, _, _ = await run("what happened to order ORD-F58611", model, tools, [])
    assert out.answer["verdict"] == "unclear"
    assert len(out.queries_requests) == 1  # no id found: nothing to follow
    headline = out.answer["headline"]
    assert "Could not be confirmed" in headline and "ORD-F58611" in headline
    assert "correlation id" in headline and "log text" in headline
    assert "scope" in out.answer and "correlationId" not in out.answer["scope"]
