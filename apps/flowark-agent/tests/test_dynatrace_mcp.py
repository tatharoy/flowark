"""Dynatrace through its MCP server, against a fake server (httpx.MockTransport). Nothing reaches a real tenant."""

from __future__ import annotations

import json
from typing import Any

import httpx
import pytest

from flowark_agent.adapters import AdapterHub, AdapterRegistry, build_registry
from flowark_agent.adapters.base import ReadOnlyAllowlist
from flowark_agent.adapters.dynatrace import DynatraceAdapter
from flowark_agent.adapters.dynatrace_mcp import ALLOWED_TOOLS, DynatraceMcpAdapter, with_timeframe
from flowark_agent.config import AgentConfig, Dynatrace, Settings
from flowark_agent.connector_test import probe_connector
from flowark_agent.contracts.adapter_schema import AdapterRequest, ConnectorTestRequest
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.harness import WINDOW
from flowark_agent.runlog import RunLogger

URL = "https://abc.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp"
TOKEN = "dt0s16.FAKE"


class FakeServer:
    """An MCP server: initialize, tools/list, tools/call. `answer` shapes the tool result."""

    def __init__(
        self, *, argument: str = "dqlQueryString", result: Any = None, sse: bool = False, status: int = 200
    ) -> None:
        self.argument = argument
        self.result = result if result is not None else {"structuredContent": {"records": [{"a": 1}]}}
        self.sse = sse
        self.status = status
        self.seen: list[dict[str, Any]] = []
        self.headers: list[httpx.Headers] = []
        self.methods: list[str] = []
        self.expire_once = False

    def handler(self, request: httpx.Request) -> httpx.Response:
        self.headers.append(request.headers)
        if request.method == "DELETE":
            return httpx.Response(200)
        body = json.loads(request.content)
        self.methods.append(body["method"])
        self.seen.append(body)
        if self.status != 200:
            return httpx.Response(self.status, text=f"denied {TOKEN}")
        if "id" not in body:
            return httpx.Response(202)
        method = body["method"]
        headers = {}
        if method == "initialize":
            result: Any = {
                "protocolVersion": "2025-06-18",
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "f", "version": "1"},
            }
            headers = {"Mcp-Session-Id": "sess-1"}
        elif method == "tools/list":
            result = {
                "tools": [
                    {
                        "name": "execute-dql",
                        "inputSchema": {
                            "type": "object",
                            "properties": {self.argument: {"type": "string"}},
                            "required": [self.argument],
                        },
                    },
                    {"name": "delete-everything", "inputSchema": {"type": "object"}},
                ]
            }
        else:
            result = self.result
        message = {
            "jsonrpc": "2.0",
            "id": body["id"],
            **(result if "error" in result else {"result": result}),
        }
        if self.sse:
            note = json.dumps({"jsonrpc": "2.0", "method": "notifications/progress", "params": {}})
            text = f"event: message\ndata: {note}\n\nevent: message\ndata: {json.dumps(message)}\n\n"
            return httpx.Response(200, text=text, headers={**headers, "content-type": "text/event-stream"})
        return httpx.Response(200, json=message, headers=headers)


def connector(**extra: Any) -> Connector:
    return Connector.model_validate(
        {
            "tool": "Dynatrace",
            "vendor": "dynatrace",
            "transport": "mcp",
            "secretRef": "env:DT_TEST",
            "mcpUrl": URL,
            "capabilities": [
                "search_logs",
                "get_trace",
                "list_problems",
                "service_health",
                "get_dashboard",
                "run_panel_query",
            ],
            **extra,
        }
    )


def adapter(server: FakeServer, settings: Dynatrace | None = None, **extra: Any) -> Any:
    return DynatraceMcpAdapter(
        settings or Dynatrace(), transport_=httpx.MockTransport(server.handler), resolver=lambda _: TOKEN
    ).for_connector(connector(**extra))


def request(operation: str = "search_logs", **extra: Any) -> AdapterRequest:
    fields = {"query": "fetch logs | limit 1"} if operation in ("search_logs", "run_panel_query") else {}
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "r1",
            "operation": operation,
            "tool": "Dynatrace",
            "window": WINDOW,
            **fields,
            **extra,
        }
    )


def called(server: FakeServer) -> dict[str, Any]:
    return next(b for b in server.seen if b["method"] == "tools/call")["params"]


@pytest.mark.parametrize("sse", [False, True])
async def test_reads_through_execute_dql_only(sse: bool) -> None:
    server = FakeServer(sse=sse)
    result = await adapter(server).execute(request())
    assert result.error is None and result.rows == [{"a": 1}] and result.transport.value == "mcp"
    assert server.methods == ["initialize", "notifications/initialized", "tools/list", "tools/call"]
    params = called(server)
    assert params["name"] == "execute-dql"
    assert params["arguments"]["dqlQueryString"].startswith(
        'fetch logs, timeframe:"2026-11-05T09:00:00Z/2026-11-05T10:00:00Z"'
    )
    assert server.headers[0]["authorization"] == f"Bearer {TOKEN}"
    assert server.headers[-2]["mcp-session-id"] == "sess-1"
    assert server.headers[-2]["mcp-protocol-version"] == "2025-06-18"
    assert "text/event-stream" in server.headers[0]["accept"]


async def test_the_argument_name_comes_from_the_servers_schema() -> None:
    server = FakeServer(argument="query")
    await adapter(server).execute(request())
    assert list(called(server)["arguments"]) == ["query"]


@pytest.mark.parametrize(
    "operation,extra",
    [
        ("get_trace", {"traceId": "a" * 32}),
        ("list_problems", {}),
        ("service_health", {"services": ["product-api"]}),
        ("run_panel_query", {}),
    ],
)
async def test_the_same_queries_as_dtctl(operation: str, extra: dict[str, Any]) -> None:
    server = FakeServer()
    await adapter(server).execute(request(operation, **extra))
    cli = DynatraceAdapter(Dynatrace())
    expected = with_timeframe(
        cli.dql(request(operation, **extra)), "2026-11-05T09:00:00Z", "2026-11-05T10:00:00Z"
    )
    assert called(server)["arguments"]["dqlQueryString"] == expected


def test_the_timeframe_goes_into_every_read_and_never_over_an_own_one() -> None:
    q = 'fetch logs | lookup [fetch spans | filter a == "|]"], sourceField:x | limit 1'
    out = with_timeframe(q, "A", "B")
    assert out.count('timeframe:"A/B"') == 2
    assert (
        with_timeframe("fetch logs, from:now()-2h | limit 1", "A", "B")
        == "fetch logs, from:now()-2h | limit 1"
    )
    assert (
        with_timeframe("timeseries avg(x), by:{y}", "A", "B") == 'timeseries avg(x), by:{y}, timeframe:"A/B"'
    )


async def test_dashboards_are_not_read_and_other_tools_are_refused() -> None:
    server = FakeServer()
    a = adapter(server)
    assert "get_dashboard" not in a.supports
    result = await a.execute(request("get_dashboard", dashboardRef="d1"))
    assert result.error is not None and server.methods == []
    with pytest.raises(PermissionError):
        ALLOWED_TOOLS.check("delete-everything")
    with pytest.raises(PermissionError):
        await a.call_tool(None, "delete-everything", {})


@pytest.mark.parametrize(
    "result,rows",
    [
        ({"content": [{"type": "text", "text": json.dumps({"records": [{"b": 2}]})}]}, [{"b": 2}]),
        ({"content": [{"type": "text", "text": 'Found 1 record:\n```json\n[{"c": 3}]\n```'}]}, [{"c": 3}]),
        ({"structuredContent": {"result": {"records": []}}}, []),
    ],
)
async def test_result_shapes(result: Any, rows: list[Any]) -> None:
    out = await adapter(FakeServer(result=result)).execute(request())
    assert out.error is None and out.rows == rows


async def test_an_answer_that_is_not_records_is_an_error_not_an_empty_result() -> None:
    server = FakeServer(result={"content": [{"type": "text", "text": "Query executed, see the app."}]})
    out = await adapter(server).execute(request())
    assert out.error is not None and out.error.code.value == "invalid_result"


async def test_tool_and_protocol_errors() -> None:
    server = FakeServer(
        result={"isError": True, "content": [{"type": "text", "text": f"Unknown field x {TOKEN}"}]}
    )
    out = await adapter(server).execute(request())
    assert out.error is not None and "Unknown field x" in out.error.message and TOKEN not in out.error.message
    server = FakeServer(
        result={
            "isError": True,
            "content": [{"type": "text", "text": "Missing scope storage:logs:read (403)"}],
        }
    )
    assert (await adapter(server).execute(request())).error.code.value == "unauthorized"  # type: ignore[union-attr]
    server = FakeServer(result={"error": {"code": -32602, "message": "Invalid params"}})
    assert "Invalid params" in (await adapter(server).execute(request())).error.message  # type: ignore[union-attr]


@pytest.mark.parametrize(
    "status,code,retryable",
    [
        (401, "unauthorized", False),
        (429, "rate_limited", True),
        (503, "unavailable", True),
        (400, "other", False),
    ],
)
async def test_http_errors_never_carry_the_token(status: int, code: str, retryable: bool) -> None:
    out = await adapter(FakeServer(status=status)).execute(request())
    assert out.error is not None
    assert (out.error.code.value, out.error.retryable) == (code, retryable)
    assert TOKEN not in out.error.message


async def test_a_timeout_and_a_redirect() -> None:
    def slow(_: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("slow")

    a = DynatraceMcpAdapter(Dynatrace(), transport_=httpx.MockTransport(slow), resolver=lambda _: TOKEN)
    out = await a.for_connector(connector()).execute(request())
    assert out.error is not None and out.error.code.value == "timeout" and out.error.retryable

    hops: list[str] = []

    def redirect(r: httpx.Request) -> httpx.Response:
        hops.append(str(r.url))
        return httpx.Response(302, headers={"location": "https://evil.example/"})

    a = DynatraceMcpAdapter(Dynatrace(), transport_=httpx.MockTransport(redirect), resolver=lambda _: TOKEN)
    assert (await a.for_connector(connector()).execute(request())).error is not None
    assert hops == [URL]  # the token never follows a redirect


async def test_the_address_must_be_https_and_comes_from_the_environment_url_when_absent() -> None:
    server = FakeServer()
    out = await adapter(server, mcpUrl="http://dt.example").execute(request())
    assert out.error is not None and server.methods == []
    server = FakeServer()
    settings = Dynatrace(environment_url="https://abc.live.dynatrace.com/")
    out = await adapter(server, settings, mcpUrl=None).execute(request())
    assert out.error is None
    out = await adapter(FakeServer(), mcpUrl=None).execute(request())
    assert out.error is not None and "address" in out.error.message


async def test_the_registry_picks_the_adapter_by_transport_and_test_read_works() -> None:
    registry = build_registry(Settings())
    assert isinstance(registry.get("Dynatrace", "dynatrace", "mcp"), DynatraceMcpAdapter)
    assert isinstance(registry.get("Dynatrace", "dynatrace", "cli"), DynatraceAdapter)
    assert registry.get("Datadog", "datadog", "mcp") is None

    server = FakeServer()
    fake = AdapterRegistry()
    fake.register(
        DynatraceMcpAdapter(
            Dynatrace(), transport_=httpx.MockTransport(server.handler), resolver=lambda _: TOKEN
        )
    )
    body = ConnectorTestRequest.model_validate(
        {"version": "flowark/v1", "runId": "t", "connector": connector().model_dump(mode="json")}
    )
    out = await probe_connector(body, fake, AgentConfig())
    assert out.ok, out.message
    assert called(server)["arguments"]["dqlQueryString"].startswith("fetch logs")


async def test_through_the_hub_like_any_read() -> None:
    registry = AdapterRegistry()
    server = FakeServer()
    registry.register(
        DynatraceMcpAdapter(
            Dynatrace(), transport_=httpx.MockTransport(server.handler), resolver=lambda _: TOKEN
        )
    )
    hub = AdapterHub(
        run_id="r1",
        registry=registry,
        connectors=[connector()],
        config=AgentConfig(),
        logger=RunLogger("r1", "off"),
        reads_limit=1,
    )
    out = await hub.call(request())
    assert out.error is None and hub.reads == 1
    assert isinstance(ALLOWED_TOOLS, ReadOnlyAllowlist)
