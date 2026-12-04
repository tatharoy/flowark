from __future__ import annotations

import asyncio
import json
from typing import Any

import httpx
import pytest

from evals.runner import CASES, _script, base_tools, load_case
from flowark_agent.adapters import AdapterRegistry, ReplayAdapter
from flowark_agent.app import create_app
from flowark_agent.config import AgentConfig, Logging, Settings
from flowark_agent.context import EventSink
from flowark_agent.harness import connectors, run_request, tools_transport
from flowark_agent.llm import FakeModel
from flowark_agent.runlog import RunLogger
from flowark_agent.runs import NoModel, RunManager

QUIET = Settings(agent=AgentConfig(logging=Logging(level="off")))
CASE = next(load_case(p) for p in CASES if p.stem == "order-failed-at-payment")
VAGUE = next(load_case(p) for p in CASES if p.stem == "vague-platforms-asks-one-question")


def make_app(
    case: dict[str, Any], model: Any = None, tools: dict[str, Any] | None = None
) -> tuple[Any, RunManager]:
    registry = AdapterRegistry()
    for tool in case.get("connectors", {}):
        registry.register(ReplayAdapter(tool, case.get("recordings", [])))
    responses = base_tools()
    responses.update(case.get("tools", {}))
    manager = RunManager(
        QUIET,
        model_factory=lambda s: model or FakeModel(_script(case["model"])),
        registry_factory=lambda: registry,
        http=httpx.AsyncClient(transport=tools_transport(responses if tools is None else tools)),
    )
    return create_app(QUIET, manager), manager


def body(case: dict[str, Any], run_id: str = "api-1") -> dict[str, Any]:
    caps = {t: list(o) for t, o in case["connectors"].items()}
    return json.loads(
        run_request(
            case["question"], run_id=run_id, connectors=connectors(*caps.items()), limits=case.get("limits")
        ).model_dump_json(by_alias=True, exclude_none=True)
    )


def parse_sse(text: str, *, trail: bool = False) -> list[tuple[str, dict[str, Any]]]:
    """The events of a stream; the agent trail (always the last event) is left out unless `trail` is set."""
    out = []
    for block in text.replace("\r\n", "\n").split("\n\n"):
        lines = dict(line.split(": ", 1) for line in block.split("\n") if ": " in line)
        if "event" in lines and (trail or lines["event"] != "trace"):
            out.append((lines["event"], json.loads(lines["data"])))
    return out


async def test_healthz_and_run_streams_sse_events_named_by_type() -> None:
    app, _ = make_app(CASE)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        assert (await client.get("/healthz")).json() == {"status": "ok"}
        response = await client.post("/v1/runs", json=body(CASE))
    events = parse_sse(response.text)
    names = [name for name, _ in events]
    assert response.headers["content-type"].startswith("text/event-stream")
    assert names[0] == "progress" and "plan" in names and names[-2:] == ["answer", "usage"]
    assert names.count("system_result") == 4  # three steps and the external row
    assert [e["seq"] for _, e in events] == list(range(len(events)))
    name, trail = parse_sse(response.text, trail=True)[-1]
    assert name == "trace" and trail["data"]["status"] == "answered"
    assert all(
        e["type"] == name and e["runId"] == "api-1" and e["version"] == "flowark/v1" for name, e in events
    )


async def test_invalid_run_request_is_rejected_before_any_run() -> None:
    app, manager = make_app(CASE)
    bad = body(CASE)
    bad["version"] = "flowark/v2"
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        assert (await client.post("/v1/runs", json=bad)).status_code == 422
    assert manager.sessions == {}


async def test_model_failure_gives_a_fallback_event_not_a_crash() -> None:
    app, _ = make_app(CASE, model=NoModel())
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/runs", json=body(CASE))
    events = parse_sse(response.text)
    assert (
        events[-1][0] == "fallback" and events[-1][1]["data"]["message"] == "AI query failed, check directly"
    )
    assert "answer" not in [n for n, _ in events]


async def test_tool_failure_gives_a_fallback_event() -> None:
    app, _ = make_app(CASE, tools={})
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/runs", json=body(CASE))
    assert parse_sse(response.text)[-1][0] == "fallback"


async def test_clarification_pauses_the_stream_until_answered() -> None:
    app, manager = make_app(VAGUE)
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://agent") as client:
        post = asyncio.create_task(client.post("/v1/runs", json=body(VAGUE, "api-2")))
        for _ in range(100):  # wait until the run waits for the user
            session = manager.sessions.get("api-2")
            if session and session.answer is not None:
                break
            await asyncio.sleep(0.02)
        mismatch = await client.post(
            "/v1/runs/api-2/clarification",
            json={"version": "flowark/v1", "runId": "other", "optionId": "prod"},
        )
        accepted = await client.post(
            "/v1/runs/api-2/clarification",
            json={"version": "flowark/v1", "runId": "api-2", "optionId": "prod"},
        )
        again = await client.post(
            "/v1/runs/api-2/clarification",
            json={"version": "flowark/v1", "runId": "api-2", "optionId": "prod"},
        )
        response = await post
    names = [n for n, _ in parse_sse(response.text)]
    assert (mismatch.status_code, accepted.status_code, again.status_code) == (400, 202, 404)
    assert names.count("clarify") == 1 and names[-2:] == ["answer", "usage"]


async def test_several_clarifications_in_one_run_each_with_a_button_or_typed_text() -> None:
    case = json.loads(json.dumps(VAGUE))
    case["model"]["focus"] = [
        {
            "clarify": {
                "question": "Which area?",
                "options": [{"id": "a", "label": "A"}, {"id": "b", "label": "B"}],
            }
        },
        {
            "clarify": {
                "question": "Since when?",
                "options": [{"id": "h", "label": "Last hour"}, {"id": "d", "label": "Today"}],
            }
        },
        {"workflowId": 1, "summary": "Create Payment"},
    ]
    app, manager = make_app(case)
    sent: list[dict[str, Any]] = []
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        post = asyncio.create_task(client.post("/v1/runs", json=body(case, "api-5")))
        for payload in ({"optionId": "kind-workflow"}, {"optionId": "other", "text": "the payment one"}):
            for _ in range(200):  # wait until the run waits for the next answer
                session = manager.sessions.get("api-5")
                if session and session.answer is not None and not session.answer.done():
                    break
                await asyncio.sleep(0.02)
            sent.append(payload)
            answered = await client.post(
                "/v1/runs/api-5/clarification", json={"version": "flowark/v1", "runId": "api-5", **payload}
            )
            assert answered.status_code == 202
        response = await post
    events = parse_sse(response.text)
    clarify = [e["data"] for n, e in events if n == "clarify"]
    assert [(c["index"], c["max"], c["allowText"]) for c in clarify] == [(1, 4, True), (2, 4, True)]
    assert [n for n, _ in events][-2:] == ["answer", "usage"] and len(sent) == 2


async def test_a_typed_answer_without_other_is_refused() -> None:
    app, _ = make_app(VAGUE)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        refused = await client.post(
            "/v1/runs/x/clarification",
            json={"version": "flowark/v1", "runId": "x", "optionId": "a", "text": "hello"},
        )
    assert refused.status_code == 422


async def test_cancel_stops_a_waiting_run_and_unknown_run_is_404() -> None:
    app, manager = make_app(VAGUE)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        post = asyncio.create_task(client.post("/v1/runs", json=body(VAGUE, "api-3")))
        for _ in range(100):
            session = manager.sessions.get("api-3")
            if session and session.answer is not None:
                break
            await asyncio.sleep(0.02)
        assert (await client.delete("/v1/runs/api-3")).status_code == 202
        events = parse_sse((await post).text)
        assert (await client.delete("/v1/runs/api-3")).status_code == 404
    assert events[-1][0] == "error" and events[-1][1]["data"]["message"] == "Run cancelled"


async def test_duplicate_run_id_is_a_conflict() -> None:
    app, manager = make_app(VAGUE)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        first = asyncio.create_task(client.post("/v1/runs", json=body(VAGUE, "api-4")))
        for _ in range(100):
            if manager.sessions.get("api-4"):
                break
            await asyncio.sleep(0.02)
        assert (await client.post("/v1/runs", json=body(VAGUE, "api-4"))).status_code == 409
        await client.delete("/v1/runs/api-4")
        await first


async def test_an_invalid_event_is_dropped_and_logged_never_sent() -> None:
    import io

    sent: list[dict[str, Any]] = []
    log = io.StringIO()

    async def send(event: dict[str, Any]) -> None:
        sent.append(event)

    sink = EventSink("r1", send, RunLogger("r1", "metadata", stream=log))
    assert await sink.emit("fallback", {"reason": "nonsense", "message": "x"}) is False
    assert await sink.emit("progress", {"state": "started", "message": "ok"}) is True
    assert [e["seq"] for e in sent] == [0] and "validation_failure" in log.getvalue()


@pytest.mark.parametrize("name", ["plan", "usage"])
async def test_events_validate_against_the_contract(name: str) -> None:
    app, _ = make_app(CASE)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        events = parse_sse((await client.post("/v1/runs", json=body(CASE, f"api-{name}"))).text)
    assert any(n == name for n, _ in events)
