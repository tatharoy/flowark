"""Vendor adapter interface and the shared guard around every adapter.

An adapter reads one vendor through one transport (CLI or MCP). Every call goes through `AdapterHub`, which adds
the things no adapter may skip: the read-only allowlist, the read and time budgets, the per-tool concurrency cap,
retries with exponential backoff (only for retryable errors) and the circuit breaker.
"""

from __future__ import annotations

import asyncio
import time
from abc import ABC, abstractmethod
from collections.abc import Awaitable, Callable
from typing import Any

from ..config import AgentConfig
from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from ..contracts.common_schema import Connector
from ..runlog import RunLogger
from ..trace import CURRENT as TRACE_SPAN

# The only operations that exist, all reads. Anything else (apply, delete, create, write MCP tools) is refused.
READ_OPERATIONS = frozenset(
    {"search_logs", "get_trace", "list_problems", "service_health", "get_dashboard", "run_panel_query"}
)
VERSION = "flowark/v1"
HARD_CALL_LIMIT_SECONDS = 30.0


class ReadOnlyAllowlist:
    """Named read commands (CLI) or MCP tools an adapter may call. Real adapters (M2) check every command here."""

    def __init__(self, allowed: set[str]) -> None:
        self._allowed = frozenset(allowed)

    def check(self, command: str) -> None:
        if command not in self._allowed:
            raise PermissionError(f"command {command!r} is not on the read-only allowlist")


class VendorAdapter(ABC):
    """One vendor, one transport. Subclasses declare `tool`, `transport` and `supports`."""

    tool: str
    vendor: str = (
        ""  # the Flowark tool's vendor field (dynatrace, datadog, ...): picks this adapter for any tool name
    )
    transport: str = "cli"
    supports: frozenset[str] = frozenset()
    # The cheap reads Settings -> Connectors "Test read" may use: operation -> request fields (query, services, ...).
    probes: dict[str, dict[str, Any]] = {}  # noqa: RUF012 - read-only class data
    # Set when the vendor's CLI is not generally available yet (for example splunkctl): one sentence the answer shows as an
    # assumption whenever a read went through this adapter, so nobody takes the result for more than it is.
    experimental: str | None = None

    @abstractmethod
    async def execute(self, request: AdapterRequest) -> AdapterResult:
        """Runs one read operation and returns a normalised result. Errors go into `result.error`."""


class ConnectorAware(ABC):
    """An adapter that needs the run's connector (its secret reference and limits) to read. The hub binds one per call."""

    @abstractmethod
    def for_connector(self, connector: Connector) -> VendorAdapter: ...


def error_result(
    request: AdapterRequest, code: str, message: str, *, retryable: bool = False, transport: str = "cli"
) -> AdapterResult:
    return AdapterResult.model_validate(
        {
            "version": VERSION,
            "runId": request.runId.root,
            "stepId": request.stepId,
            "operation": request.operation.value,
            "tool": request.tool,
            "transport": transport,
            "truncated": False,
            "durationMs": 0,
            "error": {"code": code, "message": message, "retryable": retryable},
        }
    )


class AdapterRegistry:
    """Maps (tool, transport) to an adapter. M2 plugs the real dtctl, pup and MCP adapters in here."""

    def __init__(self) -> None:
        self._adapters: dict[tuple[str, str], VendorAdapter] = {}

    def register(self, adapter: VendorAdapter) -> None:
        self._adapters[(adapter.tool, adapter.transport)] = adapter

    def get(self, tool: str, vendor: str | None = None, transport: str | None = None) -> VendorAdapter | None:
        """The adapter of the tool's vendor (the admin names tools freely, so the vendor decides); without a vendor, the adapter
        registered under that exact tool name."""
        candidates = [a for a in self._adapters.values() if transport is None or a.transport == transport]
        if vendor:
            wanted = vendor.strip().lower()
            return next((a for a in candidates if a.vendor == wanted), None)
        return next((a for a in candidates if a.tool == tool), None)


def default_registry() -> AdapterRegistry:
    """The registry the service starts with. M1 has no real adapters: every read answers not_supported, so
    findings are `not_checked` and the rows keep their links. M2: register the Dynatrace and Datadog adapters here."""
    return AdapterRegistry()


def build_registry(settings: Any) -> AdapterRegistry:
    """The registry of real adapters for this installation. Datadog and Splunk are registered the same way."""
    from .datadog import DatadogAdapter  # noqa: PLC0415 - avoids an import cycle
    from .dynatrace import DynatraceAdapter  # noqa: PLC0415 - avoids an import cycle
    from .dynatrace_mcp import DynatraceMcpAdapter  # noqa: PLC0415 - avoids an import cycle
    from .splunk import SplunkAdapter  # noqa: PLC0415 - avoids an import cycle

    registry = AdapterRegistry()
    if settings.agent.dynatrace.enabled:
        registry.register(DynatraceAdapter(settings.agent.dynatrace))
        registry.register(DynatraceMcpAdapter(settings.agent.dynatrace))
    if settings.agent.datadog.enabled:
        registry.register(DatadogAdapter(settings.agent.datadog))
    if settings.agent.splunk.enabled:
        registry.register(SplunkAdapter(settings.agent.splunk))
    return registry


Sleep = Callable[[float], Awaitable[None]]


class AdapterHub:
    """The guarded entry to all adapters for one run."""

    def __init__(
        self,
        *,
        run_id: str,
        registry: AdapterRegistry,
        connectors: list[Connector],
        config: AgentConfig,
        logger: RunLogger,
        reads_limit: int,
        deadline: float | None = None,
        sleep: Sleep = asyncio.sleep,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.run_id = run_id
        self.reads = 0
        self.reads_limit = reads_limit
        self.deadline = deadline
        self._registry = registry
        self._connectors = {c.tool: c for c in connectors}
        self._config = config
        self._log = logger
        self._sleep = sleep
        self._clock = clock
        self._semaphores: dict[str, asyncio.Semaphore] = {}
        self._failures: dict[str, int] = {}
        self._open: set[str] = set()
        self.trace: Any = None  # the run's TraceRecorder: each read is a span, each attempt a child span
        self.experimental: list[
            str
        ] = []  # the notes of the experimental adapters that were read in this run, once each

    def connector(self, tool: str) -> Connector | None:
        return self._connectors.get(tool)

    def can_read(self, tool: str, operation: str) -> bool:
        connector = self._connectors.get(tool)
        return bool(connector and operation in {c.value for c in connector.capabilities})

    def budget_exhausted(self) -> str | None:
        if self.deadline is not None and self._clock() >= self.deadline:
            return "time"
        if self.reads >= self.reads_limit:
            return "reads"
        return None

    def _semaphore(self, tool: str) -> asyncio.Semaphore:
        if tool not in self._semaphores:
            connector = self._connectors.get(tool)
            cap = (connector.maxConcurrent if connector else None) or self._config.concurrency.per_tool or 4
            self._semaphores[tool] = asyncio.Semaphore(cap)
        return self._semaphores[tool]

    async def call(self, request: AdapterRequest) -> AdapterResult:
        if self.trace is None:
            return await self._call(request)
        what = (
            request.query
            or request.traceId
            or request.dashboardRef
            or ", ".join(request.services or [])
            or None
        )
        span = self.trace.start(
            "tool", f"{request.tool}: {request.operation.value}", input=self.trace.text(what)
        )
        token = TRACE_SPAN.set(span)
        try:
            result = await self._call(request)
        finally:
            TRACE_SPAN.reset(token)
        rows = result.rows or []
        self.trace.end(
            span,
            status=_span_status(result),
            rows=len(rows) if result.error is None else None,
            error=result.error.message[:500] if result.error else None,
            output=self.trace.text(rows[:3]) if rows else None,
        )
        return result

    async def _call(self, request: AdapterRequest) -> AdapterResult:
        tool, operation = request.tool, request.operation.value
        if operation not in READ_OPERATIONS:
            self._log.log(
                "error", tool=tool, status="refused", content=f"operation {operation} is not a read"
            )
            return error_result(request, "not_allowed", f"{tool}: operation {operation} is not allowed")
        if tool in self._open:
            return error_result(request, "circuit_open", f"{tool}: unavailable")
        if (exhausted := self.budget_exhausted()) is not None:
            return error_result(request, "budget_reached", f"{exhausted} budget reached")
        connector = self._connectors.get(tool)
        adapter = self._registry.get(
            tool, connector.vendor if connector else None, connector.transport.value if connector else None
        )
        if adapter is None or not self.can_read(tool, operation) or operation not in adapter.supports:
            return error_result(request, "not_supported", f"{tool}: {operation} is not available, links only")
        if isinstance(adapter, ConnectorAware):
            if connector is not None:
                adapter = adapter.for_connector(connector)
        self.reads += 1
        result = await self._with_retries(adapter, request)
        if adapter.experimental and adapter.experimental not in self.experimental:
            self.experimental.append(adapter.experimental)
        if result.error is None:
            self._failures[tool] = 0
        else:
            self._failures[tool] = self._failures.get(tool, 0) + 1
            if self._failures[tool] >= self._config.circuit_breaker.failures:
                self._open.add(tool)
                self._log.log("error", tool=tool, status="circuit_open")
                if self.trace is not None:
                    self.trace.end(
                        self.trace.start(
                            "attempt", f"Circuit opened for {tool}: skipped for the rest of the run"
                        ),
                        status="skipped",
                    )
        return result

    async def _with_retries(self, adapter: VendorAdapter, request: AdapterRequest) -> AdapterResult:
        attempts = 1 + self._config.retries.max
        result = error_result(request, "other", "no attempt made", transport=adapter.transport)
        async with self._semaphore(request.tool):
            for attempt in range(attempts):
                started = self._clock()
                span = (
                    self.trace.start("attempt", f"Attempt {attempt + 1}", attempt=attempt + 1)
                    if self.trace
                    else None
                )
                if span is not None:
                    span["_rec"] = self.trace
                token = TRACE_SPAN.set(span) if span is not None else None
                try:
                    result = await self._execute_once(adapter, request)
                finally:
                    if token is not None:
                        TRACE_SPAN.reset(token)
                if span is not None:
                    self.trace.end(
                        span,
                        status=_span_status(result),
                        error=result.error.message[:500] if result.error else None,
                        rows=len(result.rows or []) if result.error is None else None,
                    )
                self._log.log(
                    "tool_call",
                    tool=request.tool,
                    status=result.error.code.value if result.error else "ok",
                    durationMs=int((self._clock() - started) * 1000),
                    content=f"{request.operation.value} {request.query or ''} rows={len(result.rows or [])}",
                )
                if result.error is None or not result.error.retryable or attempt == attempts - 1:
                    return result
                self._log.log(
                    "retry", tool=request.tool, step=request.stepId, status=f"attempt {attempt + 2}"
                )
                if span is not None:
                    wait = self._config.retries.backoff_base_seconds * (2**attempt)
                    span["error"] = f"{span.get('error', '')} (retried after {wait:g} s)".strip()[:500]
                await self._sleep(self._config.retries.backoff_base_seconds * (2**attempt))
        return result

    def _call_limit(self) -> float:
        """No single read may outlive the run: the hard limit is what is left of the run's time (plus a short grace),
        at most `HARD_CALL_LIMIT_SECONDS`, so a call that hangs becomes a timeout error instead of a run that never ends."""
        left = (self.deadline - self._clock() + 5.0) if self.deadline is not None else HARD_CALL_LIMIT_SECONDS
        return max(1.0, min(HARD_CALL_LIMIT_SECONDS, left))

    async def _execute_once(self, adapter: VendorAdapter, request: AdapterRequest) -> AdapterResult:
        try:
            raw: Any = await asyncio.wait_for(adapter.execute(request), timeout=self._call_limit())
            return AdapterResult.model_validate(raw.model_dump(mode="json", by_alias=True))
        except TimeoutError:
            self._log.log(
                "error", tool=request.tool, status="timeout", content="the read did not finish in time"
            )
            return error_result(
                request, "timeout", f"{request.tool}: timed out", retryable=True, transport=adapter.transport
            )
        except PermissionError as exc:
            self._log.log("error", tool=request.tool, status="refused", content=str(exc))
            return error_result(request, "not_allowed", str(exc), transport=adapter.transport)
        except Exception as exc:  # an adapter bug or an invalid result is a check error, never passed on
            self._log.log("validation_failure", tool=request.tool, content=str(exc))
            return error_result(
                request, "invalid_result", f"{request.tool}: invalid result", transport=adapter.transport
            )


def _span_status(result: AdapterResult) -> str:
    """The trail's status of a read: ok, timeout, refused (not allowed), skipped (not available, budget, circuit) or failed."""
    if result.error is None:
        return "ok"
    code = result.error.code.value
    if code == "timeout":
        return "timeout"
    if code in ("not_allowed", "unauthorized"):
        return "refused"
    if code in ("not_supported", "budget_reached", "circuit_open"):
        return "skipped"
    return "failed"
