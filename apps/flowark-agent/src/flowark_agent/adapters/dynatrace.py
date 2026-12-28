"""Dynatrace, read through the official `dtctl` CLI.

Every read is a DQL query (`dtctl query`) or one dashboard read (`dtctl get dashboard`); nothing else is on the allowlist.
Flowark's own DQL from the dialects is run as it is (`search_logs`, `run_panel_query`); the queries this adapter builds
itself (trace, problems, service health) are fixed templates filled only with validated identifiers, never model-written.

Credentials: the connector's secret reference is resolved at call time and given to the process as `DT_API_TOKEN` (a
platform token with read scopes only). `dtctl` reads `DT_ENVIRONMENT_URL` and `DT_API_TOKEN` through the `${...}`
placeholders of its config file (`agent.dynatrace.config-file`, made with `dtctl config init`, safety level `readonly`).
Nothing secret is written to disk or logged.

Output: agent mode (`-A`) with `-o json` gives `{"ok": true, "result": {"records": [...]}, "context": {...}}`, or
`{"ok": false, "error": {"code", "message"}}` with exit code 3 (not signed in), 4 (not found) or 5 (not allowed).
Docs: https://github.com/dynatrace-oss/dtctl (docs/AGENT_MODE.md, docs/TOKEN_SCOPES.md).
The templates marked UNVERIFIED are checked against a real tenant in the live test.
"""

from __future__ import annotations

import json
import re
import time
from typing import Any

from ..config import Dynatrace
from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from ..contracts.common_schema import Connector
from ..secrets import SecretError, SecretResolver, resolve_secret
from .base import VERSION, ConnectorAware, ReadOnlyAllowlist, VendorAdapter, error_result
from .cli import CliResult, CliRunner, SubprocessCliRunner

TOOL = "Dynatrace"
# The only commands dtctl may be asked to run. Anything else is refused before a process starts.
ALLOWED_COMMANDS = ReadOnlyAllowlist({"query", "get dashboard"})
_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
_SERVICE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9 ._:/@()-]{0,127}$")
_RATE = re.compile(r"\b429\b|rate.?limit|too many requests", re.IGNORECASE)
_SERVER = re.compile(
    r"\b5\d\d\b|unavailable|timed? ?out|connection (refused|reset)|temporarily", re.IGNORECASE
)

PROBE_DQL = "fetch logs | limit 1"  # what Settings -> Connectors "Test read" runs
_TRACE_DQL = (
    "fetch spans | filter trace.id == {trace_id} | sort start_time asc | limit {limit}"
    " | fields start_time, trace.id, span.id, span.parent_id, span.name, duration,"
    " request.is_failed, span.status_code, service.name, dt.entity.service"  # UNVERIFIED field names on a real tenant
)
_PROBLEMS_DQL = (
    'fetch dt.davis.problems | filter event.status == "ACTIVE" | sort event.start desc | limit {limit}'
    " | fields event.start, event.name, event.category, display_id, affected_entity_ids"  # UNVERIFIED
)
# Probe spans (health checks, actuator, readiness and liveness, ping, metrics scrapes, favicon) are left out of every count and
# percentile: a service that is polled every few seconds would otherwise show the probes' latency instead of its requests'.
PROBE_WORDS = (
    "health",
    "actuator",
    "readiness",
    "liveness",
    "/ready",
    "/live",
    "/ping",
    "metrics",
    "favicon",
)
_NOT_PROBE = (
    "isNull(span.name) or not ("
    + " or ".join(f'contains(span.name, "{w}", caseSensitive: false)' for w in PROBE_WORDS)
    + ")"
)
_HEALTH_DQL = (
    "fetch spans | filter request.is_root_span == true and in(service.name, array({services}))"
    " | filter "
    + _NOT_PROBE.replace("{", "{{").replace("}", "}}")
    + " | summarize requests = count(), failed = countIf(request.is_failed == true),"
    " p50 = percentile(duration, 50), p95 = percentile(duration, 95), by: {{service.name}}"  # UNVERIFIED; duration is in ns
)


class DynatraceAdapter(VendorAdapter, ConnectorAware):
    tool = TOOL
    vendor = "dynatrace"
    transport = "cli"
    supports = frozenset(
        {"search_logs", "get_trace", "list_problems", "service_health", "get_dashboard", "run_panel_query"}
    )

    def __init__(
        self,
        settings: Dynatrace,
        *,
        runner: CliRunner | None = None,
        resolver: SecretResolver = resolve_secret,
        connector: Connector | None = None,
    ) -> None:
        self._settings = settings
        self._runner: CliRunner = runner or SubprocessCliRunner()
        self._resolver = resolver
        self._connector = connector

    probes = {  # noqa: RUF012
        "search_logs": {"query": PROBE_DQL},
        "run_panel_query": {"query": PROBE_DQL},
        "list_problems": {},
    }

    def for_connector(self, connector: Connector) -> VendorAdapter:
        return DynatraceAdapter(
            self._settings, runner=self._runner, resolver=self._resolver, connector=connector
        )

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        started = time.monotonic()
        try:
            argv, stdin, rows_from = self._plan(request)
        except ValueError as exc:
            return error_result(request, "invalid_result", f"{TOOL}: {exc}")
        env_or_error = self._environment(request)
        if isinstance(env_or_error, AdapterResult):
            return env_or_error
        result = await self._runner.run(
            argv, env=env_or_error, stdin=stdin, timeout=self._settings.timeout_seconds
        )
        return self._result(request, result, rows_from, int((time.monotonic() - started) * 1000))

    # --- building the command ---------------------------------------------------------------------------------

    def _plan(self, request: AdapterRequest) -> tuple[list[str], str | None, str]:
        op = request.operation.value
        window = [
            "--default-timeframe-start",
            _iso(request.window.from_),
            "--default-timeframe-end",
            _iso(request.window.to),
        ]
        if op == "get_dashboard":
            if not request.dashboardRef or not _ID.match(request.dashboardRef):
                raise ValueError("get_dashboard needs a valid dashboard reference")
            ALLOWED_COMMANDS.check("get dashboard")
            argv = [self._settings.binary, "get", "dashboard", request.dashboardRef, "-A", "-o", "json"]
            return argv, None, "dashboard"
        dql = self.dql(request)
        return self._query(dql, window), dql, "records"

    def dql(self, request: AdapterRequest) -> str:
        """The DQL of a read: Flowark's own query as it is, or a fixed template. The MCP adapter runs the same."""
        op = request.operation.value
        limit = min(request.maxRows or self._settings.max_rows, self._settings.max_rows)
        if op in ("search_logs", "run_panel_query"):
            if not request.query:
                raise ValueError(f"{op} needs a query")
            return str(request.query)
        if op == "get_trace":
            if not request.traceId or not _ID.match(request.traceId):
                raise ValueError("get_trace needs a valid trace id")
            return _TRACE_DQL.format(trace_id=json.dumps(request.traceId), limit=limit)
        if op == "list_problems":
            return _PROBLEMS_DQL.format(limit=limit)
        if op == "service_health":
            services = request.services or []
            if not services or any(not _SERVICE.match(s) for s in services):
                raise ValueError("service_health needs valid service names")
            return _HEALTH_DQL.format(services=", ".join(json.dumps(s) for s in services))
        raise ValueError(f"operation {op} is not supported")

    def _query(self, _dql: str, window: list[str]) -> list[str]:
        ALLOWED_COMMANDS.check("query")
        # the query goes in on stdin (-f -): no shell, no quoting, not visible in the process list
        # --spill=never: above 50 KB dtctl would otherwise write the rows to a file and answer with its path only
        return [self._settings.binary, "query", "-f", "-", "-A", "-o", "json", "-M", "--spill=never", *window]

    def _environment(self, request: AdapterRequest) -> dict[str, str] | AdapterResult:
        env: dict[str, str] = {}
        if self._settings.environment_url:
            env["DT_ENVIRONMENT_URL"] = platform_url(self._settings.environment_url)
        if self._settings.config_file:
            env["DTCTL_CONFIG"] = self._settings.config_file
        ref = self._connector.secretRef if self._connector else None
        if not ref:
            return error_result(request, "unauthorized", f"{TOOL}: no secret reference is configured")
        try:
            env["DT_API_TOKEN"] = self._resolver(ref)
        except SecretError as exc:
            return error_result(request, "unauthorized", f"{TOOL}: {exc}")
        return env

    # --- reading the answer -----------------------------------------------------------------------------------

    def _result(self, request: AdapterRequest, run: CliResult, kind: str, duration_ms: int) -> AdapterResult:
        if run.timed_out:
            return error_result(request, "timeout", f"{TOOL}: timed out", retryable=True)
        payload: dict[str, Any] | None = None
        try:
            parsed = json.loads(run.stdout) if run.stdout.strip() else None
            payload = parsed if isinstance(parsed, dict) else None
        except json.JSONDecodeError:
            payload = None
        if run.returncode != 0 or (payload is not None and payload.get("ok") is False):
            return self._failure(request, run, payload)
        if payload is None or payload.get("ok") is not True:
            return error_result(request, "invalid_result", f"{TOOL}: the answer was not valid JSON")
        body = payload.get("result")
        if not isinstance(body, dict):
            return error_result(request, "invalid_result", f"{TOOL}: the answer has no result")
        if kind == "dashboard":
            rows = _tiles(body)
        else:
            records = body.get("records")
            if not isinstance(records, list):
                return error_result(request, "invalid_result", f"{TOOL}: the answer has no records")
            # dtctl compacts rows: fields every row shares are in `constant`, each record holds the rest
            raw_constant = body.get("constant")
            constant: dict[str, Any] = raw_constant if isinstance(raw_constant, dict) else {}
            rows = [{**constant, **r} for r in records if isinstance(r, dict)]
        raw_context = payload.get("context")
        context: dict[str, Any] = raw_context if isinstance(raw_context, dict) else {}
        total = context.get("total") if isinstance(context.get("total"), int) else len(rows)
        cap = request.maxRows or self._settings.max_rows
        return AdapterResult.model_validate(
            {
                "version": VERSION,
                "runId": request.runId.root,
                "stepId": request.stepId,
                "operation": request.operation.value,
                "tool": request.tool,
                "transport": "cli",
                "rows": rows[:cap],
                "count": total,
                "truncated": bool(context.get("truncated")) or run.truncated or len(rows) > cap,
                "durationMs": duration_ms,
            }
        )

    def _failure(
        self, request: AdapterRequest, run: CliResult, payload: dict[str, Any] | None
    ) -> AdapterResult:
        raw_error = payload.get("error") if payload else None
        error: dict[str, Any] = raw_error if isinstance(raw_error, dict) else {}
        code = str(error.get("code", ""))
        message = str(error.get("message") or run.stderr.strip().splitlines()[-1:] or "failed")[:300]
        text = f"{code} {message} {run.stderr}"
        if run.returncode in (3, 5) or code in ("auth_required", "permission_denied", "insufficient_scope"):
            detail = f"{message} ({code})" if code and code not in message else message
            return error_result(request, "unauthorized", f"{TOOL}: {detail}")
        if _RATE.search(text):
            return error_result(request, "rate_limited", f"{TOOL}: rate limited", retryable=True)
        if run.returncode not in (2, 4) and _SERVER.search(text):
            return error_result(request, "unavailable", f"{TOOL}: unavailable", retryable=True)
        return error_result(request, "other", f"{TOOL}: {message}")


def platform_url(url: str) -> str:
    """dtctl talks to the platform address (`.apps.dynatrace.com`); the classic one (`.live.dynatrace.com`) is converted."""
    return url.replace(".live.dynatrace.com", ".apps.dynatrace.com")


def _iso(value: Any) -> str:
    return value.isoformat().replace("+00:00", "Z") if hasattr(value, "isoformat") else str(value)


def _tiles(dashboard: dict[str, Any]) -> list[dict[str, Any]]:
    """The panels of a dashboard that carry a DQL query, as rows {panel, query}. The document shape is UNVERIFIED:
    tiles are looked up under `tiles` or `content.tiles`, as a mapping or a list."""
    content = dashboard.get("content") if isinstance(dashboard.get("content"), dict) else dashboard
    tiles = content.get("tiles", {}) if isinstance(content, dict) else {}
    items = (
        list(tiles.values()) if isinstance(tiles, dict) else list(tiles) if isinstance(tiles, list) else []
    )
    rows: list[dict[str, Any]] = []
    for tile in items:
        if isinstance(tile, dict) and isinstance(tile.get("query"), str):
            row: dict[str, Any] = {
                "panel": str(tile.get("title") or tile.get("name") or ""),
                "query": tile["query"],
            }
            if (threshold := _threshold_of(tile)) is not None:
                row["threshold"] = threshold
            rows.append(row)
    return rows


def _threshold_of(node: Any) -> float | None:
    """The upper threshold set on a panel, when its tile carries one: the highest `value` in any `thresholds` list. The
    shape of a threshold is UNVERIFIED against a real dashboard document; without one the panel has no threshold."""
    found: list[float] = []

    def walk(item: Any) -> None:
        if isinstance(item, dict):
            for key, value in item.items():
                if key == "thresholds" and isinstance(value, list):
                    found.extend(
                        float(t["value"])
                        for t in value
                        if isinstance(t, dict)
                        and isinstance(t.get("value"), (int, float))
                        and not isinstance(t.get("value"), bool)
                    )
                else:
                    walk(value)
        elif isinstance(item, list):
            for entry in item:
                walk(entry)

    walk(node)
    return max(found) if found else None
