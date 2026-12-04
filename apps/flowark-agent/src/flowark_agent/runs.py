"""Run sessions: starts the orchestrator for a RunRequest, queues its events, waits for the one clarification, cancels."""

from __future__ import annotations

import asyncio
import contextlib
import time
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass, field
from typing import Any

import httpx

from .adapters import AdapterHub, AdapterRegistry, build_registry
from .config import Settings
from .context import AgentFailedError, EventSink, RunContext, TurnBudget
from .contracts.agents_schema import Clarification
from .contracts.run_schema import RunRequest
from .flowark_tools import FlowarkTools
from .graph import Reply, run_orchestrator
from .llm import ChatModel, ModelError, ModelReply
from .runlog import RunLogger

FALLBACK_MESSAGE = "AI query failed, check directly"


class NoModel:
    """Used when no model is configured: every call fails, so the run falls back to links."""

    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        raise ModelError("no model is configured (agent.llm.key-ref)")


def default_model_factory(settings: Settings) -> ChatModel:
    llm = settings.agent.llm
    if llm.provider == "anthropic" and llm.key_ref:
        from .llm.anthropic_model import AnthropicModel  # noqa: PLC0415 - only when a real model is needed

        return AnthropicModel(llm)
    return NoModel()


@dataclass
class RunSession:
    request: RunRequest
    events: asyncio.Queue[dict[str, Any] | None] = field(default_factory=asyncio.Queue)
    answer: asyncio.Future[Reply] | None = None
    task: asyncio.Task[None] | None = None


class DuplicateRunError(Exception):
    pass


class RunManager:
    def __init__(
        self,
        settings: Settings,
        model_factory: Callable[[Settings], ChatModel] = default_model_factory,
        registry_factory: Callable[[], AdapterRegistry] | None = None,
        http: httpx.AsyncClient | None = None,
    ) -> None:
        self.settings = settings
        self._model_factory = model_factory
        self._registry_factory = registry_factory or (lambda: build_registry(settings))
        self._http = http
        self.sessions: dict[str, RunSession] = {}

    def registry(self) -> AdapterRegistry:
        return self._registry_factory()

    def model(self) -> ChatModel:
        return self._model_factory(self.settings)

    def start(self, request: RunRequest) -> RunSession:
        run_id = request.runId.root
        if run_id in self.sessions:
            raise DuplicateRunError(run_id)
        session = RunSession(request)
        self.sessions[run_id] = session
        session.task = asyncio.create_task(self._run(session))
        return session

    async def stream(self, session: RunSession) -> AsyncIterator[dict[str, Any]]:
        try:
            while (event := await session.events.get()) is not None:
                yield event
        finally:  # the client went away: stop the run
            self.cancel(session.request.runId.root)

    def answer_clarification(self, run_id: str, option_id: str, text: str | None = None) -> bool:
        session = self.sessions.get(run_id)
        if session is None or session.answer is None or session.answer.done():
            return False
        session.answer.set_result(Reply(option_id, text))
        return True

    def cancel(self, run_id: str) -> bool:
        session = self.sessions.get(run_id)
        if session is None or session.task is None or session.task.done():
            return False
        session.task.cancel()
        return True

    async def _run(self, session: RunSession) -> None:
        request = session.request
        run_id = request.runId.root
        config = self.settings.agent
        log = RunLogger(run_id, config.logging.level)

        async def send(event: dict[str, Any]) -> None:
            await session.events.put(event)

        sink = EventSink(run_id, send, log)
        tools = FlowarkTools(request.callbackBaseUrl, request.runToken, run_id, self._http)
        hub = AdapterHub(
            run_id=run_id,
            registry=self._registry_factory(),
            connectors=list(request.connectors),
            config=config,
            logger=log,
            reads_limit=request.limits.reads,
            deadline=time.monotonic() + request.limits.timeSeconds,
        )
        orch = config.limits.orchestrator
        ctx = RunContext(
            request=request,
            config=config,
            tools=tools,
            hub=hub,
            model=self._model_factory(self.settings),
            log=log,
            sink=sink,
            orchestrator_budget=TurnBudget(
                request.limits.orchestratorMaxTurns or orch.max_turns,
                request.limits.orchestratorMaxTokens or orch.max_tokens,
            ),
        )

        async def ask(clarification: Clarification) -> Reply:
            session.answer = asyncio.get_running_loop().create_future()
            return await session.answer

        log.log("run", status="started", content=request.question)
        outcome: tuple[str | None, str | None] = (None, None)
        try:
            await run_orchestrator(ctx, ask)
            log.log("run", status="finished")
        except asyncio.CancelledError:
            await sink.emit("error", {"code": "other", "message": "Run cancelled"})
            log.log("run", status="cancelled")
            outcome = ("cancelled", "The run was cancelled, or the connection closed before an answer.")
        except (AgentFailedError, ModelError) as exc:
            log.log("error", status="agent_failed", content=str(exc))
            await sink.emit("fallback", {"reason": "agent_failed", "message": FALLBACK_MESSAGE})
            outcome = ("failed", f"The agent failed: {str(exc)[:200]}")
        except Exception as exc:  # never leak internals to the stream; the log has the type
            log.log("error", status="agent_failed", content=f"{type(exc).__name__}: {exc}")
            await sink.emit("fallback", {"reason": "agent_failed", "message": FALLBACK_MESSAGE})
            outcome = ("failed", f"The agent failed ({type(exc).__name__}).")
        finally:
            with contextlib.suppress(Exception):
                await ctx.finish_trace(*outcome)
            with contextlib.suppress(Exception):
                await tools.aclose()
            self.sessions.pop(run_id, None)
            await session.events.put(None)
