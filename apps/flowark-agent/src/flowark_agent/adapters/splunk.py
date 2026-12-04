"""Splunk, read through the official `splunkctl` CLI (open source, experimental, v0.1.x).

Four reads, all on the allowlist and nothing else: `search export` (a one-shot search: Flowark's own SPL from the dialects for
`search_logs`, a dashboard panel's search for `run_panel_query`), `dashboard show` (a dashboard's panels and their searches) and
`fired-alert list` (alerts that fired, as problems). Traces are not read through Splunk (they live in Splunk Observability or
Grafana Tempo), so `get_trace` and `service_health` are not in `supports`: the hub answers them "links only".

Read-only, honestly: `splunkctl --read-only` also blocks `search export` (a search is a POST), so searches run with `--yes` and the
guard is this module's: `check_spl` lets only reading search commands through (an allowlist, not a denylist), so `outputlookup`,
`collect`, `delete`, `sendemail`, `script`, macros and anything unknown is refused before a process starts. Every other command runs
with `--read-only`. The token's Splunk role should still be a search-only role on the indexes in question.

Credentials: the connector's secret reference is the Splunk token (a JWT from Settings -> Tokens), given to the process as
`SPLUNKCTL_TOKEN`; the management address (`https://host:8089`) is `agent.splunk.url`, given as `SPLUNKCTL_HOST`. A self-signed
certificate needs `agent.splunk.insecure: true` (splunkctl has no CA option; the default is to verify).

Output: a JSON array of rows (no envelope); a failure is a JSON error on stderr `{"error", "code"}` with exit 3 (not found), 4 (not
allowed), 5 (connection or TLS) or 1. Docs: https://github.com/splunk/splunkctl.
"""

from __future__ import annotations

import json
import re
import time
import xml.etree.ElementTree as ET
from typing import Any

from ..config import Splunk
from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from ..contracts.common_schema import Connector
from ..secrets import SecretError, SecretResolver, resolve_secret
from .base import VERSION, ConnectorAware, ReadOnlyAllowlist, VendorAdapter, error_result
from .cli import CliResult, CliRunner, SubprocessCliRunner

TOOL = "Splunk"
# The only commands splunkctl may be asked to run. Anything else is refused before a process starts.
ALLOWED_COMMANDS = ReadOnlyAllowlist({"search export", "dashboard show", "fired-alert list"})
_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")
_SERVICE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/@-]{0,127}$")
_UNAUTHORIZED = re.compile(r"\b40[13]\b|AUTH_ERROR|forbidden|unauthorized|permission", re.IGNORECASE)
_RATE = re.compile(r"\b429\b|rate.?limit|too many requests", re.IGNORECASE)
_SERVER = re.compile(
    r"\b5\d\d\b|unavailable|timed? ?out|connection (refused|reset)|temporarily", re.IGNORECASE
)
_TLS = re.compile(r"x509|certificate|tls:", re.IGNORECASE)

PROBE_QUERY = "| makeresults count=1"  # what Settings -> Connectors "Test read" runs: reaches Splunk and checks the token
MAX_PANELS = 20

# Search commands that only read (or reshape what was read). Everything else is refused, including every command that writes
# (outputlookup, outputcsv, collect, mcollect, delete, sendemail, sendalert, script, run, dump), runs saved objects (savedsearch,
# loadjob) or calls arbitrary endpoints (rest).
ALLOWED_SPL = frozenset(
    {
        "search", "where", "eval", "fields", "table", "head", "tail", "sort", "stats", "eventstats", "streamstats",
        "timechart", "chart", "top", "rare", "dedup", "rename", "rex", "regex", "spath", "mvexpand", "mvcombine",
        "makemv", "fillnull", "bin", "bucket", "makeresults", "tstats", "append", "appendcols", "join", "lookup",
        "inputlookup", "format", "transaction", "convert", "strcat", "replace", "reverse", "addtotals", "untable",
        "xyseries", "foreach", "gentimes", "metadata", "eventcount", "extract", "kv", "return", "multikv", "cluster",
        "fieldsummary", "iplocation", "geostats", "trendline", "predict", "anomalydetection", "sitop", "sirare",
        "sistats", "sitimechart", "contingency", "correlate", "associate", "arules", "nomv", "selfjoin", "set",
        "typeahead", "walklex", "mstats", "tags", "relevancy", "highlight", "abstract", "accum", "delta", "diff",
        "autoregress", "analyzefields", "bucketdir", "datamodel", "pivot", "mvfilter", "reltime", "rangemap",
    }
)  # fmt: skip
_COMMAND = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)")


def _strip_strings(spl: str) -> str:
    """The query without the text inside double quotes, so a pipe or a command name in a string is not read as a command."""
    out: list[str] = []
    in_string = False
    escaped = False
    for char in spl:
        if in_string:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                in_string = False
                out.append('"')
            continue
        if char == '"':
            in_string = True
        out.append(char)
    return "".join(out)


def check_spl(spl: str) -> None:
    """Refuses any search that is not made only of reading commands. Raises PermissionError with the offending command."""
    bare = _strip_strings(spl)
    if "`" in bare:
        raise PermissionError("search macros (backticks) are not allowed: they can hide any command")
    for segment in re.split(
        r"[|\[]", bare
    ):  # a command starts after a pipe or the opening bracket of a subsearch
        text = segment.strip().rstrip("]").strip()
        if not text:
            continue
        match = _COMMAND.match(text)
        if match is None:
            if text[0] in '"*(':
                continue  # a quoted or wildcard term of a search
            raise PermissionError(f"the search part {text[:30]!r} is not a known reading command")
        if text[match.end() :].lstrip().startswith("="):
            continue  # field=value: a term of a search, not a command
        if match.group(1).lower() not in ALLOWED_SPL:
            raise PermissionError(f"the search command {match.group(1)!r} is not on the read-only list")


class SplunkAdapter(VendorAdapter, ConnectorAware):
    tool = TOOL
    vendor = "splunk"
    transport = "cli"
    supports = frozenset({"search_logs", "list_problems", "get_dashboard", "run_panel_query"})
    experimental = (
        "Splunk is read through splunkctl, which is experimental (not GA): treat these results as a lead."
    )
    probes = {  # noqa: RUF012
        "search_logs": {"query": PROBE_QUERY},
        "run_panel_query": {"query": PROBE_QUERY},
        "list_problems": {},
    }

    def __init__(
        self,
        settings: Splunk,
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
        return SplunkAdapter(
            self._settings, runner=self._runner, resolver=self._resolver, connector=connector
        )

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        started = time.monotonic()
        try:
            argv, kind = self._plan(request)
        except PermissionError as exc:
            return error_result(request, "not_allowed", f"{TOOL}: {exc}")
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
        cap = min(request.maxRows or self._settings.max_rows, self._settings.max_rows)
        if op in ("search_logs", "run_panel_query"):
            if not request.query:
                raise ValueError(f"{op} needs a query")
            spl = (
                request.query
                if op == "search_logs"
                else _with_variables(request.query, request.variables or {})
            )
            spl = spl.strip()
            if not spl.lower().startswith(("search ", "search\n", "|")) and spl.lower() != "search":
                spl = f"search {spl}"
            check_spl(spl)
            window = [
                "--param",
                f"earliest_time={_iso(request.window.from_)}",
                "--param",
                f"latest_time={_iso(request.window.to)}",
            ]
            # a search is a POST, which --read-only would block: the SPL allowlist above is the guard
            argv = self._base("search export", spl, "--yes", "--maxout", str(cap), *window)
            return argv, "rows"
        if op == "list_problems":
            return self._base("fired-alert list", "--read-only"), "alerts"
        if op == "get_dashboard":
            if not request.dashboardRef or not _NAME.match(request.dashboardRef):
                raise ValueError("get_dashboard needs a valid dashboard name")
            return self._base("dashboard show", request.dashboardRef, "--read-only"), "dashboard"
        raise ValueError(f"operation {op} is not supported")

    def _base(self, command: str, *args: str) -> list[str]:
        ALLOWED_COMMANDS.check(command)
        flags = ["--insecure"] if self._settings.insecure else []
        seconds = max(1, int(self._settings.timeout_seconds) - 2)
        return [
            self._settings.binary,
            *flags,
            "--timeout",
            str(seconds),
            *command.split(),
            *args,
            "--output",
            "json",
        ]

    def _environment(self, request: AdapterRequest) -> dict[str, str] | AdapterResult:
        if not self._settings.url:
            return error_result(
                request, "unauthorized", f"{TOOL}: no address is configured (agent.splunk.url)"
            )
        ref = self._connector.secretRef if self._connector else None
        if not ref:
            return error_result(request, "unauthorized", f"{TOOL}: no secret reference is configured")
        try:
            token = self._resolver(ref)
        except SecretError as exc:
            return error_result(request, "unauthorized", f"{TOOL}: {exc}")
        return {"SPLUNKCTL_HOST": self._settings.url, "SPLUNKCTL_TOKEN": token}

    # --- reading the answer -----------------------------------------------------------------------------------

    def _result(self, request: AdapterRequest, run: CliResult, kind: str, duration_ms: int) -> AdapterResult:
        if run.timed_out:
            return error_result(request, "timeout", f"{TOOL}: timed out", retryable=True)
        if run.returncode != 0:
            return self._failure(request, run)
        try:
            parsed = json.loads(run.stdout) if run.stdout.strip() else []
            if parsed is None:  # splunkctl prints `null` when a search finds nothing
                parsed = []
        except json.JSONDecodeError:
            parsed = None
        if not isinstance(parsed, list):
            return error_result(request, "invalid_result", f"{TOOL}: the answer was not a JSON list")
        events = [item for item in parsed if isinstance(item, dict)]
        rows = _rows(kind, events)
        if rows is None:
            return error_result(request, "invalid_result", f"{TOOL}: the dashboard could not be read")
        cap = min(request.maxRows or self._settings.max_rows, self._settings.max_rows)
        return AdapterResult.model_validate(
            {
                "version": VERSION,
                "runId": request.runId.root,
                "stepId": request.stepId,
                "operation": request.operation.value,
                "tool": request.tool,
                "transport": "cli",
                "rows": rows[:cap],
                "count": len(rows),
                "truncated": run.truncated or (kind == "rows" and len(rows) >= cap),
                "durationMs": duration_ms,
            }
        )

    def _failure(self, request: AdapterRequest, run: CliResult) -> AdapterResult:
        text = (run.stderr or run.stdout).strip()
        message = text
        try:
            payload = json.loads(text.splitlines()[-1]) if text else None
            if isinstance(payload, dict):
                message = f"{payload.get('error', '')} {payload.get('code', '')}"
        except (json.JSONDecodeError, IndexError):
            pass
        if _TLS.search(message):
            return error_result(
                request,
                "other",
                f"{TOOL}: the certificate could not be verified; trust it or set agent.splunk.insecure for a self-signed one",
            )
        if _RATE.search(message):
            return error_result(request, "rate_limited", f"{TOOL}: rate limited", retryable=True)
        if run.returncode == 4 or _UNAUTHORIZED.search(message):
            return error_result(request, "unauthorized", f"{TOOL}: not allowed ({_short(message)})")
        if run.returncode == 5 or _SERVER.search(message):
            return error_result(request, "unavailable", f"{TOOL}: unavailable", retryable=True)
        return error_result(request, "other", f"{TOOL}: {_short(message)}")


def _short(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()[:160]


def _iso(value: Any) -> str:
    return value.isoformat().replace("+00:00", "Z") if hasattr(value, "isoformat") else str(value)


def _with_variables(query: str, variables: dict[str, Any]) -> str:
    """Fills `$service$`-style tokens of a dashboard search. A value that is not a plain name (quotes, pipes, spaces) is refused,
    so a service name can never change the shape of the search."""
    out = query
    for name, value in variables.items():
        token = f"${name}$"
        if token in out:
            text = str(value)
            if not _SERVICE.match(text):
                raise ValueError(f"the value of {token} is not a plain name")
            out = out.replace(token, text)
    return out


# --- rows --------------------------------------------------------------------------------------------------------------

_NOISE = frozenset(
    {
        "_bkt",
        "_cd",
        "_indextime",
        "_serial",
        "_si",
        "_sourcetype",
        "_subsecond",
        "splunk_server",
        "linecount",
        "punct",
    }
)


def _rows(kind: str, events: list[dict[str, Any]]) -> list[dict[str, Any]] | None:
    if kind == "alerts":
        return _problems(events)
    if kind == "dashboard":
        return _tiles(events[0]) if events else None
    return [_event_row(event) for event in events]


def _event_row(event: dict[str, Any]) -> dict[str, Any]:
    """One flat row per event: the fields the search returned, plus the fields inside a JSON log line (`message`, `level`,
    `correlationId`, `trace_id`...) where the search did not return them; a plain-text line becomes `message`."""
    row = {k: v for k, v in event.items() if k not in _NOISE}
    if isinstance(row.get("_time"), str):
        row["_time"] = _utc_time(row["_time"])
    raw = row.get("_raw")
    if isinstance(raw, str):
        parsed = _json_object(raw)
        if parsed is not None:
            for key, value in _flatten(parsed).items():
                row.setdefault(key, value)
            del row["_raw"]
        else:
            row.setdefault("message", raw)
    return row


def _utc_time(text: str) -> str:
    """Splunk writes `2026-12-04 00:41:12.112 GMT`; the rest of the agent reads ISO time (`2026-12-04T00:41:12.112Z`)."""
    match = re.fullmatch(r"(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}:\d{2}(?:\.\d+)?) (?:GMT|UTC)", text.strip())
    return f"{match.group(1)}T{match.group(2)}Z" if match else text


def _json_object(text: str) -> dict[str, Any] | None:
    if not text.lstrip().startswith("{"):
        return None
    try:
        value = json.loads(text)
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, dict) else None


def _flatten(node: dict[str, Any], prefix: str = "") -> dict[str, Any]:
    out: dict[str, Any] = {}
    for key, value in node.items():
        name = f"{prefix}{key}"
        if isinstance(value, dict):
            out.update(_flatten(value, f"{name}."))
        else:
            out[name] = value
    return out


def _problems(alerts: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """The alerts that fired (`name` "-" is the total row), one row each, titled like Dynatrace problems (`event.name`)."""
    rows: list[dict[str, Any]] = []
    for alert in alerts:
        name = str(alert.get("name", ""))
        count = alert.get("triggered_alert_count")
        number = int(count) if isinstance(count, (int, str)) and str(count).isdigit() else 0
        if name and name != "-" and number > 0:
            rows.append({"event.name": name, "count": number})
    return rows


# --- dashboards --------------------------------------------------------------------------------------------------------


def _tiles(view: dict[str, Any]) -> list[dict[str, Any]] | None:
    """The panels of a dashboard that carry a search, as rows {panel, query}: classic XML dashboards and Dashboard Studio
    definitions. A document that declares entities is refused (never parsed). None when it cannot be read."""
    data = view.get("eai:data")
    if not isinstance(data, str) or "<!DOCTYPE" in data.upper() or "<!ENTITY" in data.upper():
        return None
    try:
        root = ET.fromstring(data)  # noqa: S314 - entities and doctypes were refused above
    except ET.ParseError:
        return None
    definition = root.find("definition")
    if definition is not None and definition.text:
        return _studio_tiles(definition.text)
    rows: list[dict[str, Any]] = []
    for panel in root.iter("panel"):
        panel_title = (panel.findtext("title") or "").strip()
        for holder in panel:
            query = (holder.findtext("search/query") or "").strip()
            if query and len(rows) < MAX_PANELS:
                title = (holder.findtext("title") or panel_title).strip()
                rows.append({"panel": title or "panel", "query": query})
    return rows


def _dict(value: Any) -> dict[str, Any]:
    return value if isinstance(value, dict) else {}


def _studio_tiles(text: str) -> list[dict[str, Any]] | None:
    try:
        definition = json.loads(text)
    except json.JSONDecodeError:
        return None
    if not isinstance(definition, dict):
        return None
    sources = _dict(definition.get("dataSources"))
    rows: list[dict[str, Any]] = []
    for viz_id, viz in _dict(definition.get("visualizations")).items():
        if not isinstance(viz, dict) or len(rows) >= MAX_PANELS:
            continue
        primary = _dict(viz.get("dataSources")).get("primary")
        source = _dict(sources.get(primary)) if isinstance(primary, str) else {}
        query = _dict(source.get("options")).get("query") if source.get("type") == "ds.search" else None
        if isinstance(query, str) and query.strip():
            rows.append({"panel": str(viz.get("title") or viz_id), "query": query.strip()})
    return rows
