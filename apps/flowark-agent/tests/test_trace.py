"""The agent trail: every step of a run as a span (parent and child), sent once as the last event, whatever the outcome."""

from __future__ import annotations

import asyncio
import sys
from typing import Any

import httpx
import pytest

from flowark_agent.adapters.cli import SubprocessCliRunner
from flowark_agent.contracts.events_schema import TraceEvent
from flowark_agent.runs import NoModel
from flowark_agent.trace import CURRENT, MAX_SPANS, TraceRecorder
from tests.test_app import CASE, body, make_app, parse_sse
from tests.test_m2e import SUCCESS_ANSWER, healthy_recordings, model_script, run, tools_with_infrastructure

STEPS = [(1, "logs"), (2, "logs"), (3, "logs")]


def of(trace: dict[str, Any], kind: str) -> list[dict[str, Any]]:
    return [s for s in trace["spans"] if s["kind"] == kind]


def children(trace: dict[str, Any], span: dict[str, Any]) -> list[dict[str, Any]]:
    return [s for s in trace["spans"] if s.get("parentId") == span["id"]]


async def answered_trace() -> dict[str, Any]:
    tools = tools_with_infrastructure()
    out, _, _ = await run(
        "what happened to order ORD-F58611",
        model_script(answer=SUCCESS_ANSWER, steps=STEPS),
        tools,
        healthy_recordings(tools),
    )
    assert out.events[-1]["type"] == "trace"
    TraceEvent.model_validate(out.events[-1])
    return out.events[-1]["data"], out


# --- the recorder --------------------------------------------------------------------------------------------------


def test_spans_opened_inside_another_become_its_children_and_errors_are_recorded() -> None:
    rec = TraceRecorder("full")
    with rec.span("subagent", "Log agent: A") as outer:
        with rec.span("tool", "Splunk: search_logs") as inner:
            assert CURRENT.get() is inner
        with pytest.raises(ValueError), rec.span("tool", "Splunk: search_logs"):
            raise ValueError("boom")
    assert CURRENT.get() is None
    data = rec.build(
        status="answered", reason=None, tokens=(1, 2), cost=0.1, reads=2, reads_limit=40, time_limit_ms=90_000
    )
    first, second, third = data["spans"][1:] if data["spans"][0]["kind"] == "request" else data["spans"]
    assert (
        first["id"] == outer["id"] and second["parentId"] == outer["id"] and third["parentId"] == outer["id"]
    )
    assert third["status"] == "failed" and third["error"] == "ValueError: boom"
    assert (
        data["tokens"] == {"input": 1, "output": 2} and data["readsLimit"] == 40 and data["level"] == "full"
    )
    assert all(not k.startswith("_") for s in data["spans"] for k in s)


async def test_a_cancelled_step_is_marked_cancelled() -> None:
    rec = TraceRecorder("full")

    async def slow() -> None:
        with rec.span("subagent", "Log agent: A"):
            await asyncio.sleep(10)

    task = asyncio.create_task(slow())
    await asyncio.sleep(0.01)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task
    assert rec.spans[0]["status"] == "cancelled"


def test_metadata_level_keeps_times_and_commands_but_no_text() -> None:
    rec = TraceRecorder("metadata")
    assert rec.text("the prompt") is None
    assert rec.command(["dtctl", "query", "-f", "-"]) == "dtctl query -f -"
    assert (
        rec.build(
            status="answered",
            reason=None,
            tokens=(0, 0),
            cost=0,
            reads=0,
            reads_limit=None,
            time_limit_ms=None,
        )["level"]
        == "metadata"
    )


def test_text_and_commands_are_masked_and_capped() -> None:
    rec = TraceRecorder("full", keep=lambda: ("ORD-1",))
    assert "bob@example.com" not in (rec.text("mail bob@example.com about ORD-1") or "")
    assert "ORD-1" in (rec.text("mail bob@example.com about ORD-1") or "")
    assert len(rec.text("x" * 10_000) or "") == 4000
    assert (
        rec.command(["pup", "logs", "search", "--query=@user:bob@example.com"]).count("bob@example.com") == 0
    )


def test_a_huge_trail_is_cut_with_a_note() -> None:
    rec = TraceRecorder("metadata")
    for i in range(MAX_SPANS + 20):
        rec.end(rec.start("attempt", f"Attempt {i}"))
    spans = rec.build(
        status="answered", reason=None, tokens=(0, 0), cost=0, reads=0, reads_limit=None, time_limit_ms=None
    )["spans"]
    assert len(spans) == MAX_SPANS and spans[-1]["name"].endswith("more steps not shown")


async def test_the_cli_runner_writes_the_command_and_the_exit_code_into_the_current_attempt() -> None:
    rec = TraceRecorder("full")
    attempt = rec.start("attempt", "Attempt 1", attempt=1)
    attempt["_rec"] = rec
    token = CURRENT.set(attempt)
    try:
        result = await SubprocessCliRunner().run(
            [sys.executable, "-c", "print('[]')"], env={}, stdin=None, timeout=20
        )
    finally:
        CURRENT.reset(token)
    assert result.returncode == 0
    assert "print(" in attempt["command"] and attempt["exitCode"] == 0


# --- whole runs ------------------------------------------------------------------------------------------------------


async def test_an_answered_run_sends_its_whole_trail_last_and_the_tokens_add_up() -> None:
    trace, out = await answered_trace()
    assert trace["status"] == "answered"
    assert trace["spans"][0]["kind"] == "request" and "ORD-F58611" in trace["spans"][0]["input"]
    orchestrator = of(trace, "orchestrator")
    assert [s["name"] for s in orchestrator] == [
        "Orchestrator: focus",
        "Orchestrator: plan",
        "Orchestrator: answer",
    ]
    assert all(s["model"] and s["tokens"]["input"] > 0 for s in orchestrator)
    total = sum(s["tokens"]["input"] for s in trace["spans"] if "tokens" in s)
    assert total == trace["tokens"]["input"] == out.of("usage")[0]["total"]["input"]
    subagents = [s for s in of(trace, "subagent") if s["name"].startswith("Log agent")]
    assert len(subagents) == 3 and all(s["judge"] == "code" and "tokens" not in s for s in subagents)
    reads = [c for s in subagents for c in children(trace, s) if c["kind"] == "tool"]
    assert len(reads) == 3 and all(r["name"].endswith("search_logs") for r in reads)
    assert all(children(trace, r)[0]["kind"] == "attempt" for r in reads)
    assert any(s["name"] == "Flowark API: get_queries" for s in of(trace, "flowark_api"))
    assert trace["reads"] == out.hub.reads and trace["durationMs"] >= max(
        s["startMs"] for s in trace["spans"]
    )


async def test_a_retried_read_shows_each_attempt() -> None:
    from flowark_agent.adapters import AdapterHub, AdapterRegistry
    from flowark_agent.adapters.fake import FakeAdapter
    from flowark_agent.config import AgentConfig
    from flowark_agent.contracts.adapter_schema import AdapterRequest
    from flowark_agent.contracts.common_schema import Connector
    from flowark_agent.runlog import RunLogger

    adapter = FakeAdapter(
        "Splunk", {"search_logs": [{"error": "timeout", "message": "Splunk: timed out", "retryable": True}]}
    )
    registry = AdapterRegistry()
    registry.register(adapter)
    hub = AdapterHub(
        run_id="11111111-1111-4111-8111-111111111111",
        registry=registry,
        connectors=[
            Connector.model_validate({"tool": "Splunk", "transport": "cli", "capabilities": ["search_logs"]})
        ],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=10,
        sleep=lambda _s: asyncio.sleep(0),
    )
    hub.trace = rec = TraceRecorder("full")
    await hub.call(
        AdapterRequest.model_validate(
            {"version": "flowark/v1", "runId": "11111111-1111-4111-8111-111111111111", "stepId": "s1", "operation": "search_logs",
             "tool": "Splunk", "window": {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}, "query": "index=a"}
        )
    )  # fmt: skip
    tool = next(s for s in rec.spans if s["kind"] == "tool")
    attempts = [s for s in rec.spans if s.get("parentId") == tool["id"]]
    assert tool["status"] == "timeout" and tool["input"] == "index=a"
    assert [a["attempt"] for a in attempts] == [1, 2, 3]
    assert all(a["status"] == "timeout" for a in attempts)
    assert "retried after" in attempts[0]["error"] and "retried after" not in attempts[-1]["error"]


async def test_a_failed_run_still_sends_a_trail_with_the_reason() -> None:
    app, _ = make_app(CASE, model=NoModel())
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/runs", json=body(CASE))
    name, event = parse_sse(response.text, trail=True)[-1]
    assert name == "trace" and event["data"]["status"] == "failed"
    assert event["data"]["reason"].startswith("The agent failed")
    assert any(s["kind"] == "orchestrator" and s["status"] == "failed" for s in event["data"]["spans"])
