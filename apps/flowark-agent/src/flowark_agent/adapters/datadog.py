"""Datadog, read through the official `pup` CLI.

Five reads, all on the allowlist and nothing else: `logs search`, `traces search`, `monitors list`, `metrics query` and
`dashboards get`. Flowark's own Datadog log query from the dialects is run as it is (`search_logs`); the metric query of a
dashboard panel is run as it is (`run_panel_query`). `get_trace` is one span search by the trace id (the 32-hex id the log
lines carry, `trace_id:<id>`), its spans reshaped to the keys the Dynatrace spans have, so the same code reads both. Service
health (`service_health`) is not read yet: it is not in `supports`, so the hub answers it "links only".

Credentials: the connector's secret reference is the API key; the app key (a service account's, read scopes only) comes
from `agent.datadog.app-key-ref`. Both are given to the process as `DD_API_KEY` and `DD_APP_KEY`, never in the arguments,
never on disk, never logged. `--read-only` is always passed, so the CLI itself refuses any write.

Output: the envelope `{status, data, metadata}` (`metadata.count`, `metadata.truncated`). A failure is a non-zero exit with
the HTTP status in stderr (403 missing scope, 401 bad key, 429 rate limit).
Docs: https://github.com/DataDog/pup (docs/COMMANDS.md). The widget shapes of `dashboards get` are checked against a real
dashboard in the live test.
"""

from __future__ import annotations

import json
import re
import time
from typing import Any

from ..config import Datadog
from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from ..contracts.common_schema import Connector
from ..secrets import SecretError, SecretResolver, resolve_secret
from .base import VERSION, ConnectorAware, ReadOnlyAllowlist, VendorAdapter, error_result
from .cli import CliResult, CliRunner, SubprocessCliRunner

TOOL = "Datadog"
# The only commands pup may be asked to run. Anything else is refused before a process starts.
ALLOWED_COMMANDS = ReadOnlyAllowlist(
    {"logs search", "traces search", "monitors list", "metrics query", "dashboards get"}
)
_TRACE_ID = re.compile(r"^[0-9a-fA-F]{32}$")
MAX_TRACE_SPANS = 200
_DASHBOARD_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9-]{0,63}$")
_SERVICE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/@-]{0,127}$")
_UNAUTHORIZED = re.compile(r"\b40[13]\b|forbidden|unauthorized|invalid api key|permission", re.IGNORECASE)
_RATE = re.compile(r"\b429\b|rate.?limit|too many requests", re.IGNORECASE)
_SERVER = re.compile(
    r"\b5\d\d\b|unavailable|timed? ?out|connection (refused|reset)|temporarily", re.IGNORECASE
)
_BAD_STATES = frozenset({"alert", "warn"})
_MARKER = re.compile(r"^\s*y\s*(?:>=|>)\s*(-?\d+(?:\.\d+)?)\s*$")
# What the log rows keep from the many tags and attributes Datadog adds: the useful ones, flattened.
_TOP_KEYS = ("timestamp", "message", "status", "service", "host", "source", "trace_id", "span_id")
_DROP_ATTRIBUTE_KEYS = {"@timestamp", "service"}

PROBE_QUERY = "*"  # what Settings -> Connectors "Test read" runs
MAX_PANEL_QUERIES = 20


class DatadogAdapter(VendorAdapter, ConnectorAware):
    tool = TOOL
    vendor = "datadog"
    transport = "cli"
    supports = frozenset({"search_logs", "get_trace", "list_problems", "get_dashboard", "run_panel_query"})
    probes = {  # noqa: RUF012
        "search_logs": {"query": PROBE_QUERY},
        "list_problems": {},
    }

    def __init__(
        self,
        settings: Datadog,
        *,
        runner: CliRunner | None = None,
        resolver: SecretResolver = resolve_secret,
        connector: Connector | None = None,
    ) -> None:
        self._settings = settings
        self._runner: CliRunner = runner or SubprocessCliRunner()
        self._resolver = resolver
        self._connector = connector

    def for_connector(self, connector: Connector) -> VendorAdapter:
        return DatadogAdapter(
            self._settings, runner=self._runner, resolver=self._resolver, connector=connector
        )

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        started = time.monotonic()
        try:
            argv, kind = self._plan(request)
        except ValueError as exc:
            return error_result(request, "invalid_result", f"{TOOL}: {exc}")
        env_or_error = self._environment(request)
        if isinstance(env_or_error, AdapterResult):
            return env_or_error
        run = await self._runner.run(
            argv, env=env_or_error, stdin=None, timeout=self._settings.timeout_seconds
        )
        return self._result(request, run, kind, int((time.monotonic() - started) * 1000))

    # --- building the command ---------------------------------------------------------------------------------

    def _plan(self, request: AdapterRequest) -> tuple[list[str], str]:
        op = request.operation.value
        window = [f"--from={_iso(request.window.from_)}", f"--to={_iso(request.window.to)}"]
        limit = min(request.maxRows or self._settings.max_rows, self._settings.max_rows)
        if op == "search_logs":
            if not request.query:
                raise ValueError("search_logs needs a query")
            # `--query=<text>` as one argument: a query that starts with a dash can never become a flag
            argv = self._base(
                "logs search", f"--query={request.query}", *window, f"--limit={limit}", "--storage=indexes"
            )
            return argv, "logs"
        if op == "get_trace":
            if not request.traceId or not _TRACE_ID.match(request.traceId):
                raise ValueError("get_trace needs a valid trace id")
            argv = self._base(
                "traces search",
                f"--query=trace_id:{request.traceId.lower()}",
                *window,
                f"--limit={MAX_TRACE_SPANS}",
                "--sort=timestamp",
            )
            return argv, "trace"
        if op == "list_problems":
            return self._base("monitors list"), "monitors"
        if op == "run_panel_query":
            if not request.query:
                raise ValueError("run_panel_query needs a query")
            query = _with_variables(request.query, request.variables or {})
            return self._base("metrics query", f"--query={query}", *window), "metrics"
        if op == "get_dashboard":
            if not request.dashboardRef or not _DASHBOARD_ID.match(request.dashboardRef):
                raise ValueError("get_dashboard needs a valid dashboard reference")
            return self._base("dashboards get", request.dashboardRef), "dashboard"
        raise ValueError(f"operation {op} is not supported")

    def _base(self, command: str, *args: str) -> list[str]:
        ALLOWED_COMMANDS.check(command)
        return [self._settings.binary, "--read-only", *command.split(), *args]

    def _environment(self, request: AdapterRequest) -> dict[str, str] | AdapterResult:
        ref = self._connector.secretRef if self._connector else None
        if not ref:
            return error_result(request, "unauthorized", f"{TOOL}: no secret reference is configured")
        env = {"DD_SITE": self._settings.site, "DD_TOKEN_STORAGE": "file"}
        try:
            env["DD_API_KEY"] = self._resolver(ref)
        except SecretError as exc:
            return error_result(request, "unauthorized", f"{TOOL}: {exc}")
        try:
            env["DD_APP_KEY"] = self._resolver(self._settings.app_key_ref)
        except SecretError as exc:
            return error_result(request, "unauthorized", f"{TOOL}: the app key is not available ({exc})")
        return env

    # --- reading the answer -----------------------------------------------------------------------------------

    def _result(self, request: AdapterRequest, run: CliResult, kind: str, duration_ms: int) -> AdapterResult:
        if run.timed_out:
            return error_result(request, "timeout", f"{TOOL}: timed out", retryable=True)
        if run.returncode != 0:
            return self._failure(request, run)
        try:
            parsed = json.loads(run.stdout) if run.stdout.strip() else None
        except json.JSONDecodeError:
            parsed = None
        if not isinstance(parsed, dict) or "data" not in parsed:
            return error_result(request, "invalid_result", f"{TOOL}: the answer was not valid JSON")
        data = parsed["data"]
        raw_metadata = parsed.get("metadata")
        metadata: dict[str, Any] = raw_metadata if isinstance(raw_metadata, dict) else {}
        rows = _rows(kind, data)
        if rows is None:
            return error_result(request, "invalid_result", f"{TOOL}: the answer has an unexpected shape")
        cap = min(request.maxRows or self._settings.max_rows, self._settings.max_rows)
        if kind == "trace":
            cap = MAX_TRACE_SPANS  # a whole trace is read, not a page of it
        reported = metadata.get("count")
        count = reported if isinstance(reported, int) and kind != "monitors" else len(rows)
        return AdapterResult.model_validate(
            {
                "version": VERSION,
                "runId": request.runId.root,
                "stepId": request.stepId,
                "operation": request.operation.value,
                "tool": request.tool,
                "transport": "cli",
                "rows": rows[:cap],
                "count": max(count, len(rows)),
                "truncated": bool(metadata.get("truncated")) or run.truncated or len(rows) > cap,
                "durationMs": duration_ms,
            }
        )

    def _failure(self, request: AdapterRequest, run: CliResult) -> AdapterResult:
        text = (run.stderr or run.stdout).strip()
        last = text.splitlines()[-1][:300] if text else "failed"
        if _RATE.search(text):
            return error_result(request, "rate_limited", f"{TOOL}: rate limited", retryable=True)
        if _UNAUTHORIZED.search(text):
            return error_result(request, "unauthorized", f"{TOOL}: not allowed ({_short(last)})")
        if _SERVER.search(text):
            return error_result(request, "unavailable", f"{TOOL}: unavailable", retryable=True)
        return error_result(request, "other", f"{TOOL}: {_short(last)}")


def _short(text: str) -> str:
    return re.sub(r"\s+", " ", text)[:160]


def _iso(value: Any) -> str:
    return value.isoformat().replace("+00:00", "Z") if hasattr(value, "isoformat") else str(value)


def _with_variables(query: str, variables: dict[str, Any]) -> str:
    """Fills `$service`-style template variables of a dashboard query. A value that is not a plain name (braces, commas,
    spaces) is refused, so a service name can never change the shape of the query."""
    out = query
    for name, value in variables.items():
        text = str(value)
        if f"${name}" in out:
            if not _SERVICE.match(text):
                raise ValueError(f"the value of ${name} is not a plain name")
            out = out.replace(f"${name}", text)
    return out


def _rows(kind: str, data: Any) -> list[dict[str, Any]] | None:
    if kind == "logs":
        return [_log_row(item) for item in data] if isinstance(data, list) else None
    if kind == "trace":
        return [_span_row(item) for item in data] if isinstance(data, list) else None
    if kind == "monitors":
        return _problems(data) if isinstance(data, list) else None
    if kind == "metrics":
        return _series(data) if isinstance(data, dict) else None
    if kind == "dashboard":
        return _tiles(data) if isinstance(data, dict) else None
    return None


def _log_row(item: Any) -> dict[str, Any]:
    """One flat row per log line: the message, status, service, trace id and the line's own attributes (`correlationId`,
    `kubernetes.pod` ...). Datadog's tags are left out, except `env`."""
    attributes = item.get("attributes", {}) if isinstance(item, dict) else {}
    row: dict[str, Any] = {k: attributes[k] for k in _TOP_KEYS if attributes.get(k) not in (None, "")}
    own = attributes.get("attributes")
    if isinstance(own, dict):
        for key, value in _flatten(own).items():
            if key not in _DROP_ATTRIBUTE_KEYS and key not in row:
                row[key] = value
    for tag in attributes.get("tags") or []:
        if isinstance(tag, str) and tag.startswith("env:"):
            row["env"] = tag[4:]
    return row


def _mapping(value: Any) -> dict[str, Any]:
    return value if isinstance(value, dict) else {}


_HTTP_METHODS = frozenset({"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"})


def _span_name(attributes: dict[str, Any], http: dict[str, Any]) -> str:
    """The resource of the span; an HTTP client span whose resource is only the method ("POST") gets the path too."""
    name = str(attributes.get("resource_name") or attributes.get("operation_name") or "a span")
    if name.upper() in _HTTP_METHODS:
        path = http.get("route") or http.get("target") or _mapping(http.get("url_details")).get("path")
        if path:
            return f"{name} {path}"
    return name


def _span_row(item: Any) -> dict[str, Any]:
    """One span in the keys the Dynatrace spans have (`start_time`, `span.parent_id`, `service.name`, `duration` in
    nanoseconds, `request.is_failed`...), so the trace code does not care which vendor it came from. A span failed when
    Datadog flagged an error, OpenTelemetry says Error, or a server span answered 5xx."""
    attributes = _mapping(item.get("attributes") if isinstance(item, dict) else None)
    custom = _mapping(attributes.get("custom"))
    otel = _mapping(custom.get("otel"))
    http = _mapping(custom.get("http"))
    status = http.get("status_code")
    code = int(str(status)) if str(status).isdigit() else None
    otel_status = str(otel.get("status_code") or "")
    failed = (
        bool(attributes.get("error"))
        or otel_status.lower() == "error"
        or (code is not None and code >= 500 and attributes.get("operation_name") == "http.server.request")
    )
    row: dict[str, Any] = {
        "start_time": attributes.get("start_timestamp"),
        "trace.id": otel.get("trace_id"),
        "span.id": attributes.get("span_id"),
        "span.parent_id": attributes.get("parent_id"),
        "span.name": _span_name(attributes, http),
        "operation": attributes.get("operation_name"),
        "duration": custom.get("duration"),
        "service.name": attributes.get("service"),
        "request.is_failed": failed,
        "span.status_code": otel_status or None,
    }
    if code is not None:
        row["http.status_code"] = code
    return {k: v for k, v in row.items() if v is not None}


def _flatten(node: dict[str, Any], prefix: str = "") -> dict[str, Any]:
    out: dict[str, Any] = {}
    for key, value in node.items():
        name = f"{prefix}{key}"
        if isinstance(value, dict):
            out.update(_flatten(value, f"{name}."))
        else:
            out[name] = value
    return out


def _problems(monitors: list[Any]) -> list[dict[str, Any]]:
    """The monitors that are in Alert or Warn now, one row each, titled like Dynatrace problems (`event.name`)."""
    rows: list[dict[str, Any]] = []
    for monitor in monitors:
        if not isinstance(monitor, dict) or str(monitor.get("overall_state", "")).lower() not in _BAD_STATES:
            continue
        rows.append(
            {
                "event.name": str(monitor.get("name", "")),
                "state": monitor.get("overall_state"),
                "id": monitor.get("id"),
                "type": monitor.get("type"),
                "query": monitor.get("query"),
                "since": monitor.get("overall_state_modified"),
            }
        )
    return rows


def _series(data: dict[str, Any]) -> list[dict[str, Any]]:
    """Each metric series as a row `{metric, scope, values}`; the points without a value are dropped."""
    rows: list[dict[str, Any]] = []
    for series in data.get("series") or []:
        if not isinstance(series, dict):
            continue
        values: list[float] = []
        for point in series.get("pointlist") or []:
            if isinstance(point, (list, tuple)) and len(point) >= 2 and isinstance(point[1], (int, float)):
                values.append(float(point[1]))
        rows.append(
            {
                "metric": series.get("metric") or series.get("display_name"),
                "scope": series.get("scope"),
                "values": values,
            }
        )
    return rows


def _tiles(dashboard: dict[str, Any]) -> list[dict[str, Any]]:
    """The widgets of a dashboard that carry a metrics query, as rows {panel, query, threshold?}, groups included."""
    rows: list[dict[str, Any]] = []

    def walk(widgets: Any) -> None:
        for widget in widgets or []:
            definition = widget.get("definition") if isinstance(widget, dict) else None
            if not isinstance(definition, dict) or len(rows) >= MAX_PANEL_QUERIES:
                continue
            if definition.get("type") == "group":
                walk(definition.get("widgets"))
                continue
            query = _metrics_query(definition)
            if query:
                row: dict[str, Any] = {"panel": str(definition.get("title") or ""), "query": query}
                if (threshold := _threshold_of(definition)) is not None:
                    row["threshold"] = threshold
                rows.append(row)

    walk(dashboard.get("widgets"))
    return rows


def _metrics_query(definition: dict[str, Any]) -> str | None:
    for request in definition.get("requests") or []:
        if not isinstance(request, dict):
            continue
        if isinstance(request.get("q"), str) and request["q"]:
            return str(request["q"])
        for query in request.get("queries") or []:
            if isinstance(query, dict) and query.get("data_source") == "metrics" and query.get("query"):
                return str(query["query"])
    return None


def _threshold_of(definition: dict[str, Any]) -> float | None:
    """The panel's own limit: a red conditional format of a value widget (`> 5`) or an error marker of a graph (`y > 800`)."""
    found: list[float] = []
    for request in definition.get("requests") or []:
        for fmt in (request.get("conditional_formats") or []) if isinstance(request, dict) else []:
            if (
                isinstance(fmt, dict)
                and "red" in str(fmt.get("palette", "")).lower()
                and fmt.get("comparator") in (">", ">=")
                and isinstance(fmt.get("value"), (int, float))
                and not isinstance(fmt.get("value"), bool)
            ):
                found.append(float(fmt["value"]))
    for marker in definition.get("markers") or []:
        match = _MARKER.match(str(marker.get("value", ""))) if isinstance(marker, dict) else None
        if match:
            found.append(float(match.group(1)))
    return max(found) if found else None
