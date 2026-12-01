from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import httpx
import pytest

from flowark_agent.flowark_tools import FlowarkTools, ToolError

EXAMPLES = Path(__file__).resolve().parents[3] / "docs" / "schema" / "agents" / "examples"


def example(name: str) -> dict[str, Any]:
    return json.loads((EXAMPLES / f"{name}.json").read_text(encoding="utf-8"))  # type: ignore[no-any-return]


def client(handler: httpx.MockTransport) -> FlowarkTools:
    return FlowarkTools("http://api:8080/", "tok", "run-7f3a", httpx.AsyncClient(transport=handler))


async def test_calls_each_tool_with_bearer_token_version_and_run_id() -> None:
    seen: list[tuple[str, str, dict[str, Any]]] = []
    responses = {
        "list_scope": "ListScopeResponse",
        "get_workflow": "GetWorkflowResponse",
        "get_queries": "GetQueriesResponse",
        "get_system_context": "GetSystemContextResponse",
        "get_connectors": "GetConnectorsResponse",
    }

    def handler(request: httpx.Request) -> httpx.Response:
        tool = request.url.path.rsplit("/", 1)[1]
        seen.append((tool, request.headers["authorization"], json.loads(request.content)))
        assert request.url.path.startswith("/api/v1/internal/agent-tools/")
        return httpx.Response(200, json=example(responses[tool]))

    tools = client(httpx.MockTransport(handler))
    assert (await tools.list_scope("payments")).systems[0].name.startswith("Order")
    assert (await tools.get_workflow(1)).name == "Create Payment"
    assert (await tools.get_queries(identifier="ord-1", workflow_id=1)).mode.value == "A"
    assert (await tools.get_system_context(2)).name == "Payment API"
    assert (await tools.get_connectors()).connectors[0].tool == "Splunk"
    await tools.aclose()
    assert [s[0] for s in seen] == list(responses)
    assert all(
        s[1] == "Bearer tok" and s[2]["version"] == "flowark/v1" and s[2]["runId"] == "run-7f3a" for s in seen
    )
    assert seen[2][2]["identifier"] == "ord-1" and "systemId" not in seen[2][2]


@pytest.mark.parametrize(
    ("status", "code"),
    [
        (401, "unauthorized"),
        (403, "unauthorized"),
        (404, "other"),
        (429, "rate_limited"),
        (503, "unavailable"),
    ],
)
async def test_error_envelope_becomes_a_tool_error(status: int, code: str) -> None:
    envelope = {"timestamp": "t", "status": status, "error": "Err", "message": "nope"}
    tools = client(httpx.MockTransport(lambda r: httpx.Response(status, json=envelope)))
    with pytest.raises(ToolError) as caught:
        await tools.list_scope()
    assert caught.value.code == code and "nope" in caught.value.message and caught.value.status == status


async def test_non_json_error_body_still_gives_a_tool_error() -> None:
    tools = client(httpx.MockTransport(lambda r: httpx.Response(502, text="bad gateway")))
    with pytest.raises(ToolError) as caught:
        await tools.get_connectors()
    assert caught.value.code == "unavailable"


async def test_invalid_response_is_an_invalid_result_error() -> None:
    tools = client(httpx.MockTransport(lambda r: httpx.Response(200, json={"version": "flowark/v1"})))
    with pytest.raises(ToolError) as caught:
        await tools.get_connectors()
    assert caught.value.code == "invalid_result"


async def test_network_failures() -> None:
    def boom(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectTimeout("slow")

    with pytest.raises(ToolError) as caught:
        await client(httpx.MockTransport(boom)).list_scope()
    assert caught.value.code == "timeout"

    def refuse(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectError("down")

    with pytest.raises(ToolError) as caught2:
        await client(httpx.MockTransport(refuse)).list_scope()
    assert caught2.value.code == "unavailable"
