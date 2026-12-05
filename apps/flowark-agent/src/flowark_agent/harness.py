"""Offline run harness: recorded Flowark-tool responses, scripted FakeModel, fake or replayed adapters.

Used by the tests and the evals so a whole run needs no network, no live tool and no model key.
"""

from __future__ import annotations

import io
import time
from dataclasses import dataclass, field
from typing import Any

import httpx

from .adapters import AdapterHub, AdapterRegistry, VendorAdapter
from .config import AgentConfig
from .context import EventSink, RunContext, TurnBudget
from .contracts.common_schema import Connector
from .contracts.run_schema import RunRequest
from .flowark_tools import FlowarkTools
from .graph import AskUser, Reply, run_orchestrator
from .llm import ChatModel
from .runlog import RunLogger

WINDOW = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}


def run_request(
    question: str = "what happened?",
    *,
    run_id: str = "run-test",
    connectors: list[dict[str, Any]] | None = None,
    limits: dict[str, Any] | None = None,
    **extra: Any,
) -> RunRequest:
    return RunRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": run_id,
            "productId": 1,
            "environmentId": 3,
            "environment": "production",
            "question": question,
            "window": WINDOW,
            "runToken": "tok",
            "callbackBaseUrl": "http://flowark-api:8080",
            "limits": {"timeSeconds": 60, "reads": 40, **(limits or {})},
            "connectors": connectors or [],
            **extra,
        }
    )


def tools_transport(
    responses: dict[str, Any], seen: list[tuple[str, dict[str, Any]]] | None = None
) -> httpx.MockTransport:
    """Serves recorded tool responses. A value is the response body, a list of bodies (one per call, the last repeats), or
    {"by": "systemId", "responses": {"6": body}} to pick by a request field; {"status": 503, "body": {...}} is an error."""
    counters: dict[str, int] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        import json

        tool = request.url.path.rsplit("/", 1)[1]
        body = json.loads(request.content)
        if seen is not None:
            seen.append((tool, body))
        spec = responses.get(tool)
        if spec is None:
            return httpx.Response(
                404,
                json={
                    "timestamp": "t",
                    "status": 404,
                    "error": "Not Found",
                    "message": f"no recording for {tool}",
                },
            )
        if isinstance(spec, dict) and "by" in spec:
            spec = spec["responses"].get(str(body.get(spec["by"])))
            if spec is None:
                return httpx.Response(
                    404,
                    json={"timestamp": "t", "status": 404, "error": "Not Found", "message": "unknown system"},
                )
        if isinstance(spec, list):
            index = min(counters.get(tool, 0), len(spec) - 1)
            counters[tool] = counters.get(tool, 0) + 1
            spec = spec[index]
        if isinstance(spec, dict) and "status" in spec and "body" in spec:
            return httpx.Response(spec["status"], json=spec["body"])
        return httpx.Response(200, json={**spec, "runId": body["runId"]})

    return httpx.MockTransport(handler)


@dataclass
class RunOutcome:
    events: list[dict[str, Any]] = field(default_factory=list)
    logs: str = ""
    hub: AdapterHub | None = None
    model_calls: list[tuple[str, str, str, str]] = field(default_factory=list)
    queries_requests: list[dict[str, Any]] = field(
        default_factory=list
    )  # the get_queries bodies the agent sent

    def of(self, kind: str) -> list[dict[str, Any]]:
        return [e["data"] for e in self.events if e["type"] == kind]

    @property
    def answer(self) -> dict[str, Any]:
        return self.of("answer")[0]

    def row(self, system_name: str) -> dict[str, Any]:
        return next(r for r in self.answer["systems"] if r["systemName"] == system_name)


async def run_offline(
    *,
    request: RunRequest,
    tool_responses: dict[str, Any],
    model: ChatModel,
    adapters: list[VendorAdapter],
    config: AgentConfig | None = None,
    choose: str | list[str] | None = None,
    log_level: str = "off",
    sleeps: list[float] | None = None,
) -> RunOutcome:
    config = config or AgentConfig()
    outcome = RunOutcome()
    log_stream = io.StringIO()
    logger = RunLogger(request.runId.root, log_level, stream=log_stream)

    async def send(event: dict[str, Any]) -> None:
        outcome.events.append(event)

    async def sleep(seconds: float) -> None:
        if sleeps is not None:
            sleeps.append(seconds)

    registry = AdapterRegistry()
    for adapter in adapters:
        registry.register(adapter)
    deadline = time.monotonic() + request.limits.timeSeconds
    hub = AdapterHub(
        run_id=request.runId.root,
        registry=registry,
        connectors=list(request.connectors),
        config=config,
        logger=logger,
        reads_limit=request.limits.reads,
        deadline=deadline,
        sleep=sleep,
    )
    seen: list[tuple[str, dict[str, Any]]] = []
    tools = FlowarkTools(
        request.callbackBaseUrl,
        request.runToken,
        request.runId.root,
        httpx.AsyncClient(transport=tools_transport(tool_responses, seen)),
    )
    orch = config.limits.orchestrator
    ctx = RunContext(
        request=request,
        config=config,
        tools=tools,
        hub=hub,
        model=model,
        log=logger,
        sink=EventSink(request.runId.root, send, logger),
        orchestrator_budget=TurnBudget(
            request.limits.orchestratorMaxTurns or orch.max_turns,
            request.limits.orchestratorMaxTokens or orch.max_tokens,
        ),
    )

    script = [choose] if isinstance(choose, str) else list(choose or [])

    async def ask(clarification: Any) -> str | Reply:
        # a scripted answer per question: an option id, "text:<words>" (Something else) or "first"; the first option when the script ran out
        step = script.pop(0) if script else "first"
        if step.startswith("text:"):
            return Reply("other", step[5:])
        return clarification.options[0].id if step == "first" else step

    ask_user: AskUser = ask
    await run_orchestrator(ctx, ask_user)
    await ctx.finish_trace()
    await tools.aclose()
    outcome.queries_requests = [b for name, b in seen if name == "get_queries"]
    outcome.logs = log_stream.getvalue()
    outcome.hub = hub
    outcome.model_calls = getattr(model, "calls", [])
    return outcome


def connectors(*specs: tuple[str, list[str]]) -> list[dict[str, Any]]:
    return [
        Connector(tool=t, transport="cli", capabilities=caps).model_dump(mode="json") for t, caps in specs
    ]
