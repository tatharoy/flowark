"""A read that hangs becomes a timeout error inside the run's time budget, never a run that never ends."""

from __future__ import annotations

import asyncio

from flowark_agent.adapters import AdapterHub, AdapterRegistry, VendorAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.runlog import RunLogger

WINDOW = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}


class Hanging(VendorAdapter):
    tool = "Hang"
    supports = frozenset({"search_logs"})

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        await asyncio.sleep(3600)
        raise AssertionError("unreachable")


async def test_a_hanging_read_times_out_inside_the_run_deadline() -> None:
    registry = AdapterRegistry()
    registry.register(Hanging())
    connector = Connector.model_validate(
        {"tool": "Hang", "transport": "cli", "capabilities": ["search_logs"]}
    )
    now = [100.0]
    hub = AdapterHub(
        run_id="run-1",
        registry=registry,
        connectors=[connector],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=5,
        deadline=100.2,
        clock=lambda: now[0],
        sleep=lambda s: asyncio.sleep(0),
    )
    request = AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "run-1",
            "operation": "search_logs",
            "tool": "Hang",
            "query": "x",
            "window": WINDOW,
        }
    )
    started = asyncio.get_event_loop().time()
    result = await hub.call(request)
    assert result.error is not None and result.error.code.value == "timeout"
    assert asyncio.get_event_loop().time() - started < 30
