"""Client for the Flowark tools served by the Java API (the agent service has no database of its own).

POST {callbackBaseUrl}/api/v1/internal/agent-tools/{tool} with `Authorization: Bearer <run token>`, where tool is
list_scope, get_workflow, get_queries, get_system_context or get_connectors. Bodies and responses are the
messages of flowark-tools.schema.json (always with `version` and `runId`); errors are the API's error envelope.
"""

from __future__ import annotations

from typing import Any, TypeVar

import httpx
from pydantic import BaseModel, ValidationError

from .contracts import flowark_tools_schema as t

VERSION = "flowark/v1"
M = TypeVar("M", bound=BaseModel)


class ToolError(Exception):
    """A Flowark tool call failed. `code` is a contract ErrorCode value."""

    def __init__(self, code: str, message: str, status: int | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status = status


def _code_for(status: int) -> str:
    if status in (401, 403):
        return "unauthorized"
    if status == 429:
        return "rate_limited"
    if status >= 500:
        return "unavailable"
    return "other"


class FlowarkTools:
    def __init__(
        self,
        base_url: str,
        token: str,
        run_id: str,
        client: httpx.AsyncClient | None = None,
        timeout: float = 10.0,
    ) -> None:
        self._base = base_url.rstrip("/")
        self._token = token
        self._run_id = run_id
        self._client = client or httpx.AsyncClient(timeout=timeout)
        self._owns_client = client is None
        self.trace: Any = None  # the run's TraceRecorder: each call becomes a span of the agent trail

    async def aclose(self) -> None:
        if self._owns_client:
            await self._client.aclose()

    async def _call(self, tool: str, body: dict[str, Any], response_model: type[M]) -> M:
        if self.trace is None:
            return await self._post(tool, body, response_model)
        with self.trace.span("flowark_api", f"Flowark API: {tool}", input=self.trace.text(body)):
            return await self._post(tool, body, response_model)

    async def _post(self, tool: str, body: dict[str, Any], response_model: type[M]) -> M:
        payload = {
            "version": VERSION,
            "runId": self._run_id,
            **{k: v for k, v in body.items() if v is not None},
        }
        try:
            response = await self._client.post(
                f"{self._base}/api/v1/internal/agent-tools/{tool}",
                json=payload,
                headers={"Authorization": f"Bearer {self._token}"},
            )
        except httpx.TimeoutException as exc:
            raise ToolError("timeout", f"Flowark {tool}: timed out") from exc
        except httpx.HTTPError as exc:
            raise ToolError("unavailable", f"Flowark {tool}: {exc.__class__.__name__}") from exc
        if response.status_code >= 400:
            message = f"Flowark {tool}: HTTP {response.status_code}"
            try:
                envelope = t.common_schema.ErrorEnvelope.model_validate(response.json())
                message = f"Flowark {tool}: {envelope.message}"
            except (ValueError, ValidationError):
                pass
            raise ToolError(_code_for(response.status_code), message, response.status_code)
        try:
            return response_model.model_validate(response.json())
        except (ValueError, ValidationError) as exc:
            raise ToolError("invalid_result", f"Flowark {tool}: invalid response") from exc

    async def list_scope(self, query: str | None = None) -> t.ListScopeResponse:
        return await self._call("list_scope", {"query": query}, t.ListScopeResponse)

    async def get_workflow(self, workflow_id: int) -> t.GetWorkflowResponse:
        return await self._call("get_workflow", {"workflowId": workflow_id}, t.GetWorkflowResponse)

    async def get_queries(
        self,
        *,
        identifier: str | None = None,
        identifier_role: str | None = None,
        workflow_id: int | None = None,
        system_id: int | None = None,
        window: dict[str, str] | None = None,
        errors_only: bool | None = None,
        region: str | None = None,
    ) -> t.GetQueriesResponse:
        body = {
            "identifier": identifier,
            "identifierRole": identifier_role,
            "workflowId": workflow_id,
            "systemId": system_id,
            "window": window,
            "errorsOnly": errors_only,
            "region": region,
        }
        return await self._call("get_queries", body, t.GetQueriesResponse)

    async def get_system_context(
        self, system_id: int, region: str | None = None
    ) -> t.GetSystemContextResponse:
        return await self._call(
            "get_system_context", {"systemId": system_id, "region": region}, t.GetSystemContextResponse
        )

    async def get_connectors(self) -> t.GetConnectorsResponse:
        return await self._call("get_connectors", {}, t.GetConnectorsResponse)
