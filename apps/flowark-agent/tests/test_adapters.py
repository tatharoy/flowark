from __future__ import annotations

import io
from typing import Any

import pytest

from flowark_agent.adapters import (
    AdapterHub,
    AdapterRegistry,
    FakeAdapter,
    ReadOnlyAllowlist,
    ReplayAdapter,
    VendorAdapter,
    default_registry,
)
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.runlog import RunLogger

W = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}


def request(operation: str = "search_logs", tool: str = "Splunk", query: str | None = "q1") -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "r1",
            "operation": operation,
            "tool": tool,
            "query": query,
            "window": W,
        }
    )


def connector(tool: str = "Splunk", caps: list[str] | None = None, **extra: Any) -> Connector:
    return Connector.model_validate(
        {"tool": tool, "transport": "cli", "capabilities": caps or ["search_logs", "get_trace"], **extra}
    )


def make_hub(
    adapters: list[VendorAdapter],
    connectors: list[Connector],
    sleeps: list[float] | None = None,
    reads: int = 10,
    log: io.StringIO | None = None,
    **cfg: Any,
) -> AdapterHub:
    registry = AdapterRegistry()
    for adapter in adapters:
        registry.register(adapter)

    async def sleep(seconds: float) -> None:
        if sleeps is not None:
            sleeps.append(seconds)

    return AdapterHub(
        run_id="r1",
        registry=registry,
        connectors=connectors,
        config=AgentConfig.model_validate(cfg),
        logger=RunLogger("r1", "full", stream=log or io.StringIO()),
        reads_limit=reads,
        sleep=sleep,
    )


async def test_successful_read_counts_one_read() -> None:
    hub = make_hub([FakeAdapter("Splunk", {"search_logs": [[{"m": "x"}]]})], [connector()])
    result = await hub.call(request())
    assert result.error is None and result.rows == [{"m": "x"}] and hub.reads == 1


async def test_retries_twice_with_exponential_backoff_then_gives_the_error() -> None:
    sleeps: list[float] = []
    adapter = FakeAdapter("Splunk", {"search_logs": [{"error": "unavailable", "retryable": True}]})
    hub = make_hub([adapter], [connector()], sleeps)
    result = await hub.call(request())
    assert result.error is not None and result.error.code.value == "unavailable"
    assert len(adapter.requests) == 3 and sleeps == [1.0, 2.0]
    assert hub.reads == 1  # one logical read, however many attempts


async def test_does_not_retry_an_error_that_is_not_retryable() -> None:
    sleeps: list[float] = []
    adapter = FakeAdapter(
        "Splunk", {"search_logs": [{"error": "unauthorized", "message": "Splunk: 401, token expired"}]}
    )
    hub = make_hub([adapter], [connector()], sleeps)
    result = await hub.call(request())
    assert result.error is not None and result.error.message == "Splunk: 401, token expired"
    assert len(adapter.requests) == 1 and sleeps == []


async def test_a_transient_error_then_success_returns_the_success() -> None:
    adapter = FakeAdapter("Splunk", {"search_logs": [{"error": "timeout", "retryable": True}, [{"m": 1}]]})
    result = await make_hub([adapter], [connector()]).call(request())
    assert result.error is None and len(adapter.requests) == 2


async def test_circuit_breaker_opens_after_repeated_failures_and_skips_the_tool() -> None:
    adapter = FakeAdapter("Splunk", {"search_logs": [{"error": "unavailable", "retryable": True}]})
    hub = make_hub([adapter], [connector()])
    await hub.call(request(query="a"))
    await hub.call(request(query="b"))  # second failed call opens the breaker (default 2)
    calls_before = len(adapter.requests)
    skipped = await hub.call(request(query="c"))
    assert skipped.error is not None and skipped.error.code.value == "circuit_open"
    assert skipped.error.message == "Splunk: unavailable" and len(adapter.requests) == calls_before


async def test_a_success_resets_the_failure_count() -> None:
    adapter = FakeAdapter(
        "Splunk",
        {"search_logs": [{"error": "unauthorized"}, [{"m": 1}], {"error": "unauthorized"}, [{"m": 1}]]},
    )
    hub = make_hub([adapter], [connector()])
    for _ in range(4):
        result = await hub.call(request())
    assert result.error is None


async def test_refuses_an_operation_the_connector_does_not_declare_and_a_tool_without_adapter() -> None:
    hub = make_hub([FakeAdapter("Splunk")], [connector(caps=["search_logs"]), connector("Dynatrace")])
    assert (await hub.call(request("get_trace"))).error.code.value == "not_supported"  # type: ignore[union-attr]
    assert (await hub.call(request(tool="Dynatrace"))).error.code.value == "not_supported"  # type: ignore[union-attr]
    assert hub.reads == 0


async def test_default_registry_has_no_real_adapters_yet() -> None:
    hub = AdapterHub(
        run_id="r1",
        registry=default_registry(),
        connectors=[connector()],
        config=AgentConfig(),
        logger=RunLogger("r1", "off"),
        reads_limit=5,
    )
    assert (await hub.call(request())).error.code.value == "not_supported"  # type: ignore[union-attr]


async def test_reads_budget_stops_further_calls() -> None:
    hub = make_hub([FakeAdapter("Splunk", {"search_logs": [[{"m": 1}]]})], [connector()], reads=1)
    assert (await hub.call(request())).error is None
    over = await hub.call(request(query="again"))
    assert over.error is not None and over.error.code.value == "budget_reached" and hub.reads == 1


async def test_time_budget_stops_calls() -> None:
    hub = make_hub([FakeAdapter("Splunk")], [connector()])
    hub.deadline = 0.0
    assert (await hub.call(request())).error.code.value == "budget_reached"  # type: ignore[union-attr]


async def test_adapter_exception_and_invalid_result_become_an_error_never_a_result() -> None:
    class Broken(VendorAdapter):
        tool = "Splunk"
        supports = frozenset({"search_logs"})

        async def execute(self, request: AdapterRequest) -> AdapterResult:
            raise RuntimeError("boom")

    log = io.StringIO()
    result = await make_hub([Broken()], [connector()], log=log).call(request())
    assert result.error is not None and result.error.code.value == "invalid_result"
    assert "validation_failure" in log.getvalue()


async def test_adapter_refusal_is_logged() -> None:
    class Writer(VendorAdapter):
        tool = "Splunk"
        supports = frozenset({"search_logs"})

        async def execute(self, request: AdapterRequest) -> AdapterResult:
            ReadOnlyAllowlist({"search"}).check("delete")
            raise AssertionError("unreachable")

    log = io.StringIO()
    result = await make_hub([Writer()], [connector()], log=log).call(request())
    assert result.error is not None and result.error.code.value == "not_allowed"
    assert "refused" in log.getvalue()


def test_allowlist_accepts_listed_commands_only() -> None:
    allow = ReadOnlyAllowlist({"query", "get"})
    allow.check("query")
    with pytest.raises(PermissionError):
        allow.check("apply")


async def test_concurrency_cap_is_the_connectors_own() -> None:
    import asyncio

    running = 0
    peak = 0

    class Slow(FakeAdapter):
        async def execute(self, request: AdapterRequest) -> AdapterResult:
            nonlocal running, peak
            running += 1
            peak = max(peak, running)
            await asyncio.sleep(0.01)
            running -= 1
            return await super().execute(request)

    hub = make_hub([Slow("Splunk")], [connector(maxConcurrent=2)])
    await asyncio.gather(*(hub.call(request(query=str(i))) for i in range(6)))
    assert peak == 2


async def test_replay_adapter_matches_operation_tool_and_query() -> None:
    recordings = [
        {"operation": "search_logs", "tool": "Splunk", "query": "q1", "result": [{"m": "one"}]},
        {"operation": "search_logs", "tool": "Splunk", "result": {"rows": [{"m": "any"}], "count": 40}},
        {"operation": "search_logs", "tool": "Other", "result": [{"m": "other"}]},
    ]
    hub = make_hub([ReplayAdapter("Splunk", recordings)], [connector()])
    assert (await hub.call(request(query="q1"))).rows == [{"m": "one"}]
    other = await hub.call(request(query="zzz"))
    assert other.rows == [{"m": "any"}] and other.count == 40
