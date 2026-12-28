"""Test read of one connector (Settings -> Connectors): one probe read through the adapter hub, shown once, never stored.

With a `query` in the request (Attributes & Tools -> Check all systems) the same single read runs that log search
in place of the vendor's fixed probe, and the answer says whether it found anything. Only counts leave: never a record.

The probe goes through the same guard as every read (allowlist, retries, circuit breaker, secret resolution). The answer says
in a sentence whether it worked and never carries a secret: a value the connector's secret reference resolves to is
replaced if it ever shows up in an error text.
"""

from __future__ import annotations

import time
from datetime import UTC, datetime, timedelta
from typing import Any

from .adapters import AdapterHub, AdapterRegistry
from .adapters.base import VERSION
from .config import AgentConfig
from .contracts.adapter_schema import AdapterRequest, ConnectorTestRequest, ConnectorTestResult
from .contracts.common_schema import Connector
from .runlog import RunLogger
from .secrets import resolve_secret

# The reads a probe may use, in order of preference: the first one the connector offers and the adapter supports.
PROBE_ORDER = ("search_logs", "run_panel_query", "list_problems")
DEFAULT_WINDOW = timedelta(minutes=15)
PROBE_SECONDS = 30


def _result(
    request: ConnectorTestRequest,
    ok: bool,
    message: str,
    started: float,
    rows: int | None = None,
    matches: int | None = None,
) -> ConnectorTestResult:
    body: dict[str, Any] = {
        "version": VERSION,
        "runId": request.runId.root,
        "ok": ok,
        "message": message[:300],
        "durationMs": int((time.monotonic() - started) * 1000),
    }
    if rows is not None:
        body["rows"] = rows
    if matches is not None:
        body["matches"] = matches
    return ConnectorTestResult.model_validate(body)


def _redact(text: str, connector: Connector) -> str:
    if connector.secretRef:
        try:
            secret = resolve_secret(connector.secretRef)
        except Exception:  # noqa: BLE001 - an unreadable reference has nothing to redact
            return text
        if secret:
            return text.replace(secret, "***")
    return text


async def probe_connector(
    request: ConnectorTestRequest, registry: AdapterRegistry, config: AgentConfig
) -> ConnectorTestResult:
    """Never raises: every failure is `ok: false` with a reason."""
    started = time.monotonic()
    connector = request.connector
    try:
        adapter = registry.get(connector.tool, connector.vendor, connector.transport.value)
        if adapter is None:
            who = f"vendor {connector.vendor}" if connector.vendor else f"tool {connector.tool}"
            return _result(request, False, f"no adapter for {who}", started)
        capabilities = {c.value for c in connector.capabilities}
        if request.query is not None:
            # a given log search: only through search_logs, and only when this connection allows it
            if "search_logs" not in capabilities or "search_logs" not in adapter.supports:
                return _result(
                    request,
                    False,
                    f"{connector.tool}: searching logs is not allowed for this connection",
                    started,
                )
            operation: str | None = "search_logs"
            arguments: dict[str, Any] = {"query": request.query}
        else:
            operation = next(
                (
                    o
                    for o in PROBE_ORDER
                    if o in capabilities and o in adapter.supports and o in adapter.probes
                ),
                None,
            )
            if operation is None:
                return _result(
                    request, False, f"{connector.tool}: no read to test with these capabilities", started
                )
            arguments = adapter.probes[operation]
        end = request.window.to if request.window else datetime.now(UTC)
        start = request.window.from_ if request.window else end - DEFAULT_WINDOW
        read = AdapterRequest.model_validate(
            {
                "version": VERSION,
                "runId": request.runId.root,
                "operation": operation,
                "tool": connector.tool,
                "window": {"from": start.isoformat(), "to": end.isoformat()},
                "maxRows": 1,
                **arguments,
            }
        )
        hub = AdapterHub(
            run_id=request.runId.root,
            registry=registry,
            connectors=[connector],
            config=config,
            logger=RunLogger(request.runId.root, config.logging.level),
            reads_limit=1,
            deadline=time.monotonic() + PROBE_SECONDS,
        )
        result = await hub.call(read)
        if result.error is not None:
            reason = result.error.message
            code = result.error.code.value
            text = reason if code in reason else f"{reason} ({code})"
            return _result(request, False, _redact(text, connector), started)
        rows = len(result.rows or [])
        if request.query is not None:
            matches = result.count if result.count is not None else rows
            found = f"found {matches} record{'' if matches == 1 else 's'}" if matches else "found nothing"
            return _result(request, True, f"{connector.tool}: the search {found}", started, rows, matches)
        return _result(
            request,
            True,
            f"{connector.tool}: read worked ({rows} row{'' if rows == 1 else 's'})",
            started,
            rows,
        )
    except Exception:  # noqa: BLE001 - a test read must always answer; the cause is in the logs, not in the answer
        return _result(request, False, f"{connector.tool}: the test read could not run", started)
