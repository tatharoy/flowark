"""Dynatrace, read through its remote MCP server: only the `execute-dql` tool, with the same queries the `dtctl` adapter runs.

Address: the connector's `mcpUrl` (Flowark fills in `https://<id>.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/
servers/dynatrace-mcp/mcp`); without it, built from `agent.dynatrace.environment-url`. https only, no redirects. The token is a
platform token by secret reference, sent as `Authorization: Bearer` (scopes `mcp-gateway:servers:read`,
`mcp-gateway:servers:invoke` and the read scopes the queries need).

Protocol: MCP Streamable HTTP with the `initialize` handshake (revisions 2025-11-25 and earlier), JSON or SSE answers,
`Mcp-Session-Id` and `MCP-Protocol-Version`. A server that speaks only the stateless 2026-07-28 revision is not supported.
Every read is its own short session, closed with DELETE.

Only two server requests are made besides the handshake: `tools/list` (to learn how `execute-dql` names its arguments) and
`tools/call` of `execute-dql`; every other tool is refused in code.

UNVERIFIED on a real tenant: the argument name of `execute-dql` (read from the tool's `inputSchema`; `dqlQueryString`,
`query` or `dqlStatement` expected), the shape of its result (records as structured content, as JSON text or in a fenced
block are read; anything else is an error, never "no records"), and that a `timeframe:` parameter written into `fetch` and
`timeseries` sets the window (`dtctl` sets it with `--default-timeframe-*` flags; the tool has no documented equivalent).
Dashboards are not read through MCP: they stay links.
Docs: https://docs.dynatrace.com/docs/dynatrace-intelligence/dynatrace-mcp,
https://modelcontextprotocol.io/specification/2025-06-18/basic/transports
"""

from __future__ import annotations

import json
import re
import time
from typing import Any
from urllib.parse import urlsplit

import httpx

from ..config import Dynatrace
from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from ..contracts.common_schema import Connector
from ..dql import blank_out
from ..secrets import SecretError, SecretResolver, resolve_secret
from .base import VERSION, ConnectorAware, ReadOnlyAllowlist, VendorAdapter, error_result
from .dynatrace import TOOL, DynatraceAdapter, _iso, platform_url

ALLOWED_TOOLS = ReadOnlyAllowlist({"execute-dql"})
PROTOCOL_VERSION = "2025-11-25"
MCP_PATH = "/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp"
MAX_BYTES = 2_000_000
_ARGUMENT_NAMES = ("dqlQueryString", "query", "dqlStatement", "dql")
_LIMIT_NAMES = ("maxResultRecords", "recordLimit", "maxRecords")
_STARTS_READ = re.compile(r"(?:^|\[)\s*(fetch|timeseries)\b", re.IGNORECASE)
_OWN_TIME = re.compile(r"\b(?:from|to|timeframe)\s*:", re.IGNORECASE)
_AUTH = re.compile(
    r"\b40[13]\b|unauthori[sz]ed|forbidden|missing scope|insufficient.?scope|permission", re.IGNORECASE
)
_RATE = re.compile(r"\b429\b|rate.?limit|too many requests", re.IGNORECASE)
_FENCE = re.compile(r"```(?:json)?\s*(.*?)```", re.DOTALL)


def with_timeframe(query: str, start: str, end: str) -> str:
    """The window written into every `fetch` / `timeseries` (also inside brackets) that does not set its own time."""
    code = blank_out(query)
    inserts: list[int] = []
    for match in _STARTS_READ.finditer(code):
        depth, i = 0, match.end()
        while i < len(code):
            char = code[i]
            if char in "[({":
                depth += 1
            elif char in "])}":
                if depth == 0:
                    break
                depth -= 1
            elif char == "|" and depth == 0:
                break
            i += 1
        if not _OWN_TIME.search(code[match.end() : i]):
            inserts.append(len(query[:i].rstrip()))
    for at in reversed(inserts):
        query = f'{query[:at]}, timeframe:"{start}/{end}"{query[at:]}'
    return query


class McpError(Exception):
    def __init__(self, code: str, message: str, *, retryable: bool = False) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.retryable = retryable


def _classify(text: str) -> McpError:
    if _AUTH.search(text):
        return McpError("unauthorized", text)
    if _RATE.search(text):
        return McpError("rate_limited", text, retryable=True)
    return McpError("other", text)


class _Session:
    """One MCP session over one HTTP client: initialize, a few requests, DELETE."""

    def __init__(self, client: httpx.AsyncClient, url: str, token: str) -> None:
        self._client = client
        self._url = url
        self._token = token
        self._session: str | None = None
        self._version: str | None = None
        self._next = 0

    def _headers(self) -> dict[str, str]:
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json, text/event-stream"}
        if self._session:
            headers["Mcp-Session-Id"] = self._session
        if self._version:
            headers["MCP-Protocol-Version"] = self._version
        return headers

    async def request(self, method: str, params: dict[str, Any]) -> dict[str, Any]:
        self._next += 1
        message = {"jsonrpc": "2.0", "id": self._next, "method": method, "params": params}
        async with self._client.stream("POST", self._url, json=message, headers=self._headers()) as response:
            self._check(response)
            if method == "initialize":
                self._session = response.headers.get("mcp-session-id")
            reply = await self._reply(response, self._next)
        if "error" in reply:
            error = reply["error"] if isinstance(reply["error"], dict) else {}
            raise _classify(f"{error.get('message') or 'request failed'} ({error.get('code')})")
        result = reply.get("result")
        if not isinstance(result, dict):
            raise McpError("invalid_result", "the server's answer has no result")
        return result

    async def notify(self, method: str) -> None:
        message = {"jsonrpc": "2.0", "method": method}
        response = await self._client.post(self._url, json=message, headers=self._headers())
        self._check(response)

    async def open(self) -> None:
        result = await self.request(
            "initialize",
            {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {},
                "clientInfo": {"name": "flowark-agent", "version": "1.0"},
            },
        )
        self._version = str(result.get("protocolVersion") or PROTOCOL_VERSION)
        await self.notify("notifications/initialized")

    async def close(self) -> None:
        if not self._session:
            return
        try:
            await self._client.delete(self._url, headers=self._headers())
        except httpx.HTTPError:
            pass  # the read is done; a server may also answer 405

    @staticmethod
    def _check(response: httpx.Response) -> None:
        status = response.status_code
        if status in (401, 403):
            raise McpError("unauthorized", f"the server refused the token (HTTP {status})")
        if status == 429:
            raise McpError("rate_limited", "rate limited", retryable=True)
        if status >= 500:
            raise McpError("unavailable", f"unavailable (HTTP {status})", retryable=True)
        if status >= 300:
            raise McpError("other", f"the server answered HTTP {status}")

    @staticmethod
    async def _reply(response: httpx.Response, request_id: int) -> dict[str, Any]:
        """The JSON-RPC response with our id: the whole body, or the matching `data:` of an event stream."""
        sse = "text/event-stream" in response.headers.get("content-type", "")
        size, data, body = 0, [], []
        async for line in response.aiter_lines():
            size += len(line)
            if size > MAX_BYTES:
                raise McpError("invalid_result", "the answer is too large")
            if not sse:
                body.append(line)
            elif line.startswith("data:"):
                data.append(line[5:].lstrip())
            elif not line and data:
                if (found := _parse(("\n").join(data))) and found.get("id") == request_id:
                    return found
                data = []
        found = _parse("\n".join(data if sse else body))
        if found is None or found.get("id") != request_id:
            raise McpError("invalid_result", "the server's answer was not valid JSON-RPC")
        return found


def _parse(text: str) -> dict[str, Any] | None:
    try:
        value = json.loads(text)
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, dict) else None


def _records_in(value: Any) -> list[dict[str, Any]] | None:
    """Records in a decoded value: a list of rows, or a mapping with `records` (maybe under `result`)."""
    if isinstance(value, dict):
        if isinstance(value.get("records"), list):
            value = value["records"]
        else:
            return _records_in(value.get("result")) if isinstance(value.get("result"), dict) else None
    if isinstance(value, list) and all(isinstance(r, dict) for r in value):
        return value
    return None


def _texts(result: dict[str, Any]) -> list[str]:
    content = result.get("content")
    items = content if isinstance(content, list) else []
    return [str(c.get("text", "")) for c in items if isinstance(c, dict) and c.get("type") == "text"]


def records_of(result: dict[str, Any]) -> list[dict[str, Any]] | None:
    if (found := _records_in(result.get("structuredContent"))) is not None:
        return found
    for text in _texts(result):
        for candidate in [text, *_FENCE.findall(text)]:
            try:
                decoded = json.loads(candidate.strip())
            except json.JSONDecodeError:
                continue
            if (found := _records_in(decoded)) is not None:
                return found
    return None


class DynatraceMcpAdapter(VendorAdapter, ConnectorAware):
    tool = TOOL
    vendor = "dynatrace"
    transport = "mcp"
    supports = frozenset({"search_logs", "get_trace", "list_problems", "service_health", "run_panel_query"})
    probes = DynatraceAdapter.probes

    def __init__(
        self,
        settings: Dynatrace,
        *,
        transport_: httpx.AsyncBaseTransport | None = None,
        resolver: SecretResolver = resolve_secret,
        connector: Connector | None = None,
    ) -> None:
        self._settings = settings
        self._transport = transport_
        self._resolver = resolver
        self._connector = connector
        self._queries = DynatraceAdapter(settings)  # builds the DQL: one place for both transports

    def for_connector(self, connector: Connector) -> VendorAdapter:
        return DynatraceMcpAdapter(
            self._settings, transport_=self._transport, resolver=self._resolver, connector=connector
        )

    def _url(self) -> str:
        url = (self._connector.mcpUrl if self._connector else None) or (
            platform_url(self._settings.environment_url).rstrip("/") + MCP_PATH
            if self._settings.environment_url
            else None
        )
        if not url:
            raise McpError("other", "no MCP server address is configured")
        parts = urlsplit(url)
        if parts.scheme != "https" or not parts.hostname or parts.username:
            raise McpError("not_allowed", "the MCP server address must be an https URL without a user name")
        return url

    async def call_tool(self, session: _Session, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        ALLOWED_TOOLS.check(name)
        return await session.request("tools/call", {"name": name, "arguments": arguments})

    async def _arguments(self, session: _Session, query: str, limit: int) -> dict[str, Any]:
        tools = (await session.request("tools/list", {})).get("tools")
        tool = next((t for t in tools or [] if isinstance(t, dict) and t.get("name") == "execute-dql"), None)
        if tool is None:
            raise McpError("not_allowed", "the server has no execute-dql tool")
        schema: dict[str, Any] = tool.get("inputSchema") or {}
        properties: dict[str, Any] = schema.get("properties") or {}
        name = next((n for n in _ARGUMENT_NAMES if n in properties), None)
        if name is None:
            required = [
                r for r in schema.get("required") or [] if properties.get(r, {}).get("type") == "string"
            ]
            if len(required) != 1:
                raise McpError(
                    "invalid_result", "execute-dql has no argument for the query that Flowark knows"
                )
            name = required[0]
        arguments: dict[str, Any] = {name: query}
        if (cap := next((n for n in _LIMIT_NAMES if n in properties), None)) is not None:
            arguments[cap] = limit
        return arguments

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        started = time.monotonic()
        token = ""
        try:
            if request.operation.value not in self.supports:
                return error_result(
                    request, "not_supported", f"{TOOL}: not read through MCP, links only", transport="mcp"
                )
            window = (_iso(request.window.from_), _iso(request.window.to))
            query = with_timeframe(self._queries.dql(request), *window)
            url = self._url()
            ref = self._connector.secretRef if self._connector else None
            if not ref:
                raise McpError("unauthorized", "no secret reference is configured")
            token = self._resolver(ref)
            cap = request.maxRows or self._settings.max_rows
            result = await self._run(url, token, query, min(cap, self._settings.max_rows))
            if result.get("isError"):
                raise _classify(" ".join(_texts(result))[:300] or "the query failed")
            rows = records_of(result)
            if rows is None:
                raise McpError("invalid_result", "the answer holds no records Flowark can read")
        except ValueError as exc:
            return error_result(request, "invalid_result", f"{TOOL}: {exc}", transport="mcp")
        except SecretError as exc:
            return error_result(request, "unauthorized", f"{TOOL}: {exc}", transport="mcp")
        except McpError as exc:
            message = exc.message.replace(token, "***") if token else exc.message
            return error_result(
                request, exc.code, f"{TOOL}: {message[:300]}", retryable=exc.retryable, transport="mcp"
            )
        except httpx.TimeoutException:
            return error_result(request, "timeout", f"{TOOL}: timed out", retryable=True, transport="mcp")
        except httpx.HTTPError as exc:
            return error_result(
                request, "unavailable", f"{TOOL}: {type(exc).__name__}", retryable=True, transport="mcp"
            )
        return AdapterResult.model_validate(
            {
                "version": VERSION,
                "runId": request.runId.root,
                "stepId": request.stepId,
                "operation": request.operation.value,
                "tool": request.tool,
                "transport": "mcp",
                "rows": rows[:cap],
                "count": len(rows),
                "truncated": len(rows) > cap,
                "durationMs": int((time.monotonic() - started) * 1000),
            }
        )

    async def _run(self, url: str, token: str, query: str, limit: int) -> dict[str, Any]:
        async with httpx.AsyncClient(
            transport=self._transport, timeout=self._settings.timeout_seconds, follow_redirects=False
        ) as client:
            session = _Session(client, url, token)
            try:
                await session.open()
                arguments = await self._arguments(session, query, limit)
                return await self.call_tool(session, "execute-dql", arguments)
            finally:
                await session.close()
