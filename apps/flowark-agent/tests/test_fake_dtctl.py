"""The real SubprocessCliRunner, DynatraceAdapter and AdapterHub driven through a fake `dtctl` process.

No mocks of the runner: a launcher script stands in for the binary, so what is checked is what dtctl would really receive:
its arguments, the query on stdin, its environment, how a timeout ends it, and how its answers and failures are read.
"""

from __future__ import annotations

import hashlib
import json
import sys
import time
from pathlib import Path
from typing import Any

import httpx
import pytest

from evals.runner import base_tools
from flowark_agent.adapters import AdapterHub, AdapterRegistry
from flowark_agent.adapters.cli import SubprocessCliRunner
from flowark_agent.adapters.dynatrace import DynatraceAdapter
from flowark_agent.app import create_app
from flowark_agent.config import AgentConfig, CircuitBreaker, Dynatrace, Logging, Retries, Settings
from flowark_agent.contracts.adapter_schema import AdapterRequest
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.harness import connectors, run_request, tools_transport
from flowark_agent.llm import FakeModel
from flowark_agent.runlog import RunLogger
from flowark_agent.runs import RunManager

SECRET = "dt0s16.AAAA.SECRETVALUE"
WINDOW = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}
FAKE = Path(__file__).parent / "fake_dtctl.py"
CONNECTOR = Connector.model_validate(
    {
        "tool": "Dynatrace Logs",
        "vendor": "dynatrace",
        "transport": "cli",
        "capabilities": ["search_logs", "get_trace", "get_dashboard", "run_panel_query"],
        "secretRef": "env:FAKE_DT_TOKEN",
    }
)


class FakeDtctl:
    """A launcher the adapter can run as its binary, plus the scenario it answers from and the calls it saw."""

    def __init__(self, tmp: Path) -> None:
        self.tmp = tmp
        self.scenario_path = tmp / "scenario.json"
        self.calls_path = tmp / "calls"
        self.finished = tmp / "finished.txt"
        suffix = ".cmd" if sys.platform == "win32" else ""
        self.binary = tmp / f"dtctl{suffix}"
        if sys.platform == "win32":
            self.binary.write_text(
                f'@echo off\r\nset "FAKE_DTCTL_SCENARIO={self.scenario_path}"\r\n"{sys.executable}" "{FAKE}" %*\r\n',
                encoding="utf-8",
            )
        else:
            self.binary.write_text(
                f"#!/bin/sh\nFAKE_DTCTL_SCENARIO='{self.scenario_path}' exec '{sys.executable}' '{FAKE}' \"$@\"\n",
                encoding="utf-8",
            )
            self.binary.chmod(0o755)
        self.scenario(default={"records": []})

    def scenario(self, routes: list[dict[str, Any]] | None = None, default: Any = None) -> None:
        self.scenario_path.write_text(
            json.dumps(
                {
                    "calls": str(self.calls_path),
                    "state": str(self.tmp / "state.json"),
                    "finished": str(self.finished),
                    "routes": routes or [],
                    "default": default or {"records": []},
                }
            ),
            encoding="utf-8",
        )

    def calls(self) -> list[dict[str, Any]]:
        if not self.calls_path.exists():
            return []
        return [json.loads(p.read_text(encoding="utf-8")) for p in sorted(self.calls_path.glob("*.json"))]


@pytest.fixture
def dtctl(tmp_path: Path) -> FakeDtctl:
    return FakeDtctl(tmp_path)


def adapter(dtctl: FakeDtctl, timeout: float = 20.0) -> DynatraceAdapter:
    settings = Dynatrace(
        binary=str(dtctl.binary),
        environment_url="https://abc12345.apps.dynatrace.com",
        timeout_seconds=timeout,
    )
    base = DynatraceAdapter(settings, runner=SubprocessCliRunner(), resolver=lambda ref: SECRET)
    bound = base.for_connector(CONNECTOR)
    assert isinstance(bound, DynatraceAdapter)
    return bound


def request(operation: str = "search_logs", **fields: Any) -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "run-1",
            "stepId": "s1",
            "operation": operation,
            "tool": "Dynatrace Logs",
            "window": WINDOW,
            **fields,
        }
    )


def hub(dtctl: FakeDtctl, *, retries: int = 2, breaker: int = 2, timeout: float = 20.0) -> AdapterHub:
    registry = AdapterRegistry()
    registry.register(adapter(dtctl, timeout))
    config = AgentConfig(
        logging=Logging(level="off"),
        retries=Retries(max=retries, backoff_base_seconds=0.0),
        circuit_breaker=CircuitBreaker(failures=breaker),
    )
    return AdapterHub(
        run_id="run-1",
        registry=registry,
        connectors=[CONNECTOR],
        config=config,
        logger=RunLogger("run-1", "off"),
        reads_limit=20,
    )


async def test_dtctl_receives_the_right_arguments_the_query_on_stdin_and_only_the_token_it_needs(
    dtctl: FakeDtctl, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("SOME_OTHER_SECRET", "must-not-leak")
    dtctl.scenario(default={"records": [{"content": "boom", "loglevel": "ERROR"}], "context": {"total": 1}})
    query = 'fetch logs | filter contains(content, "ord-1; rm -rf / && echo $HOME `id`") | limit 50'
    result = await adapter(dtctl).execute(request(query=query))
    assert (
        result.error is None
        and result.rows == [{"content": "boom", "loglevel": "ERROR"}]
        and result.transport.value == "cli"
    )
    (call,) = dtctl.calls()
    assert call["argv"][:4] == ["query", "-f", "-", "-A"] and call["argv"][4:7] == ["-o", "json", "-M"]
    assert call["argv"][call["argv"].index("--default-timeframe-start") + 1] == "2026-11-05T09:00:00Z"
    assert call["argv"][call["argv"].index("--default-timeframe-end") + 1] == "2026-11-05T10:00:00Z"
    assert call["stdin"] == query  # byte for byte: no shell touched it, and it is not on the command line
    assert query not in " ".join(call["argv"])
    assert (
        call["token_sha256"] == hashlib.sha256(SECRET.encode()).hexdigest()
    )  # only the resolved secret, only in the environment
    assert SECRET not in json.dumps(call) and SECRET not in " ".join(call["argv"])
    assert call["env"] == {"DT_ENVIRONMENT_URL": "https://abc12345.apps.dynatrace.com"}
    assert "SOME_OTHER_SECRET" not in call["env_names"]


async def test_get_dashboard_runs_the_read_command_and_returns_panels(dtctl: FakeDtctl) -> None:
    document = {"content": {"tiles": {"1": {"title": "Lag", "query": "timeseries lag=avg(x)"}}}}
    dtctl.scenario(default={"result": document})
    result = await adapter(dtctl).execute(request("get_dashboard", dashboardRef="abc-123"))
    assert result.error is None and result.rows == [{"panel": "Lag", "query": "timeseries lag=avg(x)"}]
    assert dtctl.calls()[0]["argv"] == ["get", "dashboard", "abc-123", "-A", "-o", "json"]


async def test_an_identifier_that_could_smuggle_a_command_never_starts_a_process(dtctl: FakeDtctl) -> None:
    guard = hub(dtctl)
    bad_trace = await guard.call(request("get_trace", traceId="abc; rm -rf /"))
    bad_dashboard = await guard.call(request("get_dashboard", dashboardRef="a b && del x"))
    assert dtctl.calls() == []
    assert [bad_trace.error.code.value, bad_dashboard.error.code.value] == [
        "invalid_result",
        "invalid_result",
    ]  # type: ignore[union-attr]


@pytest.mark.parametrize(
    ("spec", "code"),
    [
        ({"error": {"code": "auth_required", "message": "not signed in"}, "exit": 3}, "unauthorized"),
        (
            {"error": {"code": "insufficient_scope", "message": "storage:logs:read missing"}, "exit": 5},
            "unauthorized",
        ),
        ({"error": {"code": "query_error", "message": "unknown function foo"}, "exit": 2}, "other"),
        ({"stdout": "this is not json", "exit": 0}, "invalid_result"),
    ],
)
async def test_failures_of_the_process_are_normalised(
    dtctl: FakeDtctl, spec: dict[str, Any], code: str
) -> None:
    dtctl.scenario(default=spec)
    result = await hub(dtctl).call(request(query="fetch logs"))
    assert result.error is not None and result.error.code.value == code
    assert SECRET not in result.error.message
    assert len(dtctl.calls()) == 1  # these are not retried


async def test_a_rate_limit_is_retried_then_reported(dtctl: FakeDtctl) -> None:
    dtctl.scenario(default={"stderr": "HTTP 429 Too Many Requests", "exit": 1})
    result = await hub(dtctl, retries=2).call(request(query="fetch logs"))
    assert result.error is not None and result.error.code.value == "rate_limited"
    assert len(dtctl.calls()) == 3  # one try and two retries


async def test_a_rate_limit_that_clears_gives_the_rows_after_a_retry(dtctl: FakeDtctl) -> None:
    dtctl.scenario(
        routes=[
            {
                "match": "fetch",
                "response": [{"stderr": "HTTP 429", "exit": 1}, {"records": [{"content": "ok"}]}],
            }
        ]
    )
    result = await hub(dtctl, retries=2).call(request(query="fetch logs"))
    assert result.error is None and result.rows == [{"content": "ok"}] and len(dtctl.calls()) == 2


async def test_the_circuit_breaker_stops_spawning_processes_after_repeated_failures(dtctl: FakeDtctl) -> None:
    dtctl.scenario(default={"error": {"code": "auth_required", "message": "not signed in"}, "exit": 3})
    guard = hub(dtctl, breaker=2)
    first = await guard.call(request(query="fetch logs"))
    second = await guard.call(request(query="fetch logs"))
    third = await guard.call(request(query="fetch logs"))
    assert [first.error.code.value, second.error.code.value] == ["unauthorized", "unauthorized"]  # type: ignore[union-attr]
    assert third.error is not None and third.error.code.value == "circuit_open"
    assert len(dtctl.calls()) == 2


async def test_a_slow_dtctl_is_stopped_at_the_time_limit(dtctl: FakeDtctl) -> None:
    dtctl.scenario(default={"records": [], "sleep": 6})
    started = time.monotonic()
    result = await hub(dtctl, retries=0, timeout=1.0).call(request(query="fetch logs"))
    assert (
        result.error is not None and result.error.code.value == "timeout" and result.error.retryable is True
    )
    assert time.monotonic() - started < 4.5
    if (
        sys.platform != "win32"
    ):  # on Windows the .cmd launcher is a parent process; a real dtctl.exe is killed directly
        time.sleep(1.5)
        assert not dtctl.finished.exists()


# --- a whole run through the real adapter ------------------------------------------------------------------------


def parse_sse(text: str) -> list[tuple[str, dict[str, Any]]]:
    out = []
    for block in text.replace("\r\n", "\n").split("\n\n"):
        lines = dict(line.split(": ", 1) for line in block.split("\n") if ": " in line)
        if "event" in lines:
            out.append((lines["event"], json.loads(lines["data"])))
    return out


async def test_a_run_posted_to_the_service_reads_dynatrace_through_the_fake_dtctl_and_streams_the_answer(
    dtctl: FakeDtctl, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("FAKE_DT_TOKEN", SECRET)
    payment_logs = [
        {"timestamp": "2026-11-05T09:14:00Z", "content": "payment started", "loglevel": "INFO"},
        {
            "timestamp": "2026-11-05T09:14:01Z",
            "content": "ERROR fraud check timeout after 30000 ms",
            "loglevel": "ERROR",
        },
    ]
    dtctl.scenario(
        routes=[
            {"match": "payment-api", "response": {"records": payment_logs, "context": {"total": 2}}},
            {
                "match": "order-api",
                "response": {"records": [{"timestamp": "2026-11-05T09:14:00Z", "content": "order accepted"}]},
            },
            {
                "match": "fraud-check",
                "response": {"records": [{"timestamp": "2026-11-05T09:14:00Z", "content": "received"}]},
            },
        ]
    )
    tools = json.loads(
        json.dumps(base_tools())
        .replace('"Splunk"', '"Dynatrace Logs"')
        .replace('"Datadog"', '"Dynatrace Logs"')
    )
    for system in tools["get_queries"]["systems"]:
        for q in system["queries"]:
            q["query"] = (
                f'fetch logs | filter dt.entity.service == "{ {"q-order": "order-api", "q-payment": "payment-api", "q-fraud": "fraud-check"}[q["queryId"]] }"'
            )
    plan = {
        "steps": [
            {"id": "s1", "systemId": 1, "signal": "logs"},
            {"id": "s2", "systemId": 2, "signal": "logs"},
            {"id": "s3", "systemId": 3, "signal": "logs"},
        ]
    }
    ok = {"status": "ok", "confidence": "confirmed", "summary": "fine", "evidence": []}
    bad = {
        "status": "failed",
        "confidence": "confirmed",
        "summary": "Payment failed: the fraud check timed out.",
        "evidence": ["ERROR fraud check timeout after 30000 ms"],
        "reason": "fraud check timeout",
    }
    model = FakeModel(
        {
            k: [json.dumps(v)]
            for k, v in {
                "focus": {"identifier": "ord-1", "workflowId": 1},
                "plan": plan,
                "log:1": ok,
                "log:2": bad,
                "log:3": ok,
                "answer": {"headline": "Payment failed at the fraud check"},
            }.items()
        }
    )
    registry = AdapterRegistry()
    registry.register(adapter(dtctl))
    quiet = Settings(agent=AgentConfig(logging=Logging(level="off")))
    manager = RunManager(
        quiet,
        model_factory=lambda s: model,
        registry_factory=lambda: registry,
        http=httpx.AsyncClient(transport=tools_transport(tools)),
    )
    body = json.loads(
        run_request(
            "what happened to ord-1?",
            run_id="live-1",
            connectors=connectors(("Dynatrace Logs", ["search_logs"])),
        ).model_dump_json(by_alias=True, exclude_none=True)
    )
    body["connectors"][0].update({"vendor": "dynatrace", "secretRef": "env:FAKE_DT_TOKEN"})
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=create_app(quiet, manager)), base_url="http://agent"
    ) as client:
        response = await client.post("/v1/runs", json=body)
    events = parse_sse(response.text)
    names = [n for n, _ in events if n != "trace"]
    assert names[-1:] != [] and (
        names[-2:] == ["answer", "usage"] and names.count("system_result") == 4
    )  # three systems and the external row
    answer = next(e["data"] for n, e in events if n == "answer")
    row = next(r for r in answer["systems"] if r["systemName"] == "Payment API")
    assert row["status"] == "failed" and row["sources"][0]["tool"] == "Dynatrace Logs"
    usage = next(e["data"] for n, e in events if n == "usage")
    assert usage["reads"] == 3
    calls = dtctl.calls()
    assert len(calls) == 3 and all(
        c["token_sha256"] == hashlib.sha256(SECRET.encode()).hexdigest() for c in calls
    )
    assert {c["stdin"].split('"')[1] for c in calls} == {"order-api", "payment-api", "fraud-check"}
    assert SECRET not in response.text and SECRET not in json.dumps(calls)
