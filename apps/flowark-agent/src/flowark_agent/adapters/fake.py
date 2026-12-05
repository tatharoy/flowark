"""Fake and replay adapters: no network, no tool. Used by tests and the evals."""

from __future__ import annotations

import json
from collections import defaultdict, deque
from pathlib import Path
from typing import Any

from ..contracts.adapter_schema import AdapterRequest, AdapterResult
from .base import READ_OPERATIONS, VERSION, VendorAdapter, error_result


def _ok(
    request: AdapterRequest, rows: list[dict[str, Any]], transport: str, count: int | None = None
) -> AdapterResult:
    return AdapterResult.model_validate(
        {
            "version": VERSION,
            "runId": request.runId.root,
            "stepId": request.stepId,
            "operation": request.operation.value,
            "tool": request.tool,
            "transport": transport,
            "rows": rows,
            "count": len(rows) if count is None else count,
            "truncated": False,
            "durationMs": 5,
        }
    )


class FakeAdapter(VendorAdapter):
    """Scripted results per operation. Each entry is rows (success), or `{"error": code, "message": ..., "retryable": bool}`.
    The last entry of a queue repeats."""

    def __init__(self, tool: str, script: dict[str, list[Any]] | None = None, transport: str = "cli") -> None:
        self.tool = tool
        self.transport = transport
        self.supports = frozenset(READ_OPERATIONS)
        self.probes = {"search_logs": {"query": "probe"}, "list_problems": {}}
        self._queues: dict[str, deque[Any]] = defaultdict(deque)
        for operation, entries in (script or {}).items():
            self._queues[operation].extend(entries)
        self.requests: list[AdapterRequest] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        self.requests.append(request)
        queue = self._queues.get(request.operation.value)
        if not queue:
            return _ok(request, [], self.transport)
        entry = queue[0] if len(queue) == 1 else queue.popleft()
        return _result_from(entry, request, self.transport)


def _result_from(entry: Any, request: AdapterRequest, transport: str) -> AdapterResult:
    if isinstance(entry, dict) and "error" in entry:
        return error_result(
            request,
            entry["error"],
            entry.get("message", f"{request.tool}: {entry['error']}"),
            retryable=bool(entry.get("retryable", False)),
            transport=transport,
        )
    if isinstance(entry, dict) and "rows" in entry:
        return _ok(request, entry["rows"], transport, entry.get("count"))
    return _ok(request, list(entry), transport)


class ReplayAdapter(VendorAdapter):
    """Replays recorded tool outputs from a JSON document: a list of
    `{"operation", "tool", "query" (optional), "result": rows | {"rows"..} | {"error"..}}`.
    A request matches the entry with the same operation and tool and, when the entry has one, the same query;
    an unrecorded request gives empty rows."""

    def __init__(self, tool: str, recordings: list[dict[str, Any]] | Path, transport: str = "cli") -> None:
        self.tool = tool
        self.transport = transport
        self.supports = frozenset(READ_OPERATIONS)
        self.probes = {"search_logs": {"query": "probe"}, "list_problems": {}}
        loaded: list[dict[str, Any]] = (
            json.loads(recordings.read_text(encoding="utf-8")) if isinstance(recordings, Path) else recordings
        )
        self._recordings = [r for r in loaded if r["tool"] == tool]

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        for entry in self._recordings:
            if entry["operation"] != request.operation.value:
                continue
            if "query" in entry and entry["query"] != (
                request.query or request.traceId or request.dashboardRef
            ):
                continue
            return _result_from(entry["result"], request, self.transport)
        return _ok(request, [], self.transport)
