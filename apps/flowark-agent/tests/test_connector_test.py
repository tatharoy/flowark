"""POST /v1/connectors/test: one probe read through a connector, shown once, never stored, never a 500, never a secret."""

from __future__ import annotations

import json
from typing import Any

import httpx
import pytest

from flowark_agent.adapters import AdapterRegistry, FakeAdapter
from flowark_agent.adapters.cli import CliResult
from flowark_agent.adapters.dynatrace import DynatraceAdapter
from flowark_agent.app import create_app
from flowark_agent.config import AgentConfig, Dynatrace, Logging, Retries, Settings
from flowark_agent.runs import RunManager

QUIET = Settings(
    agent=AgentConfig(logging=Logging(level="off"), retries=Retries(max=2, backoff_base_seconds=0.0))
)
WINDOW = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T09:15:00Z"}
SECRET = "dt0s16.TOPSECRET.VALUE"


def connector(**fields: Any) -> dict[str, Any]:
    base = {
        "tool": "Dynatrace Logs",
        "vendor": "dynatrace",
        "transport": "cli",
        "capabilities": ["search_logs"],
        "secretRef": "env:TEST_CT_TOKEN",
    }
    return {**base, **fields}


def request(conn: dict[str, Any], window: bool = True) -> dict[str, Any]:
    body: dict[str, Any] = {"version": "flowark/v1", "runId": "test-1", "connector": conn}
    if window:
        body["window"] = WINDOW
    return body


class OneShotRunner:
    def __init__(self, *results: CliResult) -> None:
        self.results = list(results)
        self.calls: list[dict[str, Any]] = []

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        self.calls.append({"argv": argv, "env": env, "stdin": stdin})
        return self.results.pop(0) if len(self.results) > 1 else self.results[0]


def ok(records: list[dict[str, Any]]) -> CliResult:
    return CliResult(0, json.dumps({"ok": True, "result": {"kind": "records", "records": records}}), "")


def app_with(*adapters: Any) -> Any:
    registry = AdapterRegistry()
    for adapter in adapters:
        registry.register(adapter)
    manager = RunManager(QUIET, model_factory=lambda s: None, registry_factory=lambda: registry)  # type: ignore[arg-type,return-value]
    return create_app(QUIET, manager)


async def post(app: Any, body: dict[str, Any]) -> httpx.Response:
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        return await client.post("/v1/connectors/test", json=body)


def dynatrace(runner: OneShotRunner, token: str = SECRET) -> DynatraceAdapter:
    return DynatraceAdapter(Dynatrace(), runner=runner, resolver=lambda ref: token)


async def test_a_working_connector_reads_one_row_with_the_probe_query() -> None:
    runner = OneShotRunner(ok([{"content": "hello"}]))
    response = await post(app_with(dynatrace(runner)), request(connector()))
    body = response.json()
    assert response.status_code == 200
    assert body["ok"] is True and body["rows"] == 1 and body["runId"] == "test-1"
    assert "read worked" in body["message"] and body["durationMs"] >= 0
    assert runner.calls[0]["stdin"] == "fetch logs | limit 1"
    assert runner.calls[0]["env"]["DT_API_TOKEN"] == SECRET  # the adapter uses it, the answer never shows it
    assert SECRET not in response.text


async def test_the_window_defaults_to_the_last_fifteen_minutes() -> None:
    runner = OneShotRunner(ok([]))
    await post(app_with(dynatrace(runner)), request(connector(), window=False))
    argv = runner.calls[0]["argv"]
    start = argv[argv.index("--default-timeframe-start") + 1]
    end = argv[argv.index("--default-timeframe-end") + 1]
    assert start < end and start.endswith("Z") and end.endswith("Z")


@pytest.mark.parametrize(
    ("result", "needle"),
    [
        (
            CliResult(
                5,
                json.dumps(
                    {
                        "ok": False,
                        "error": {"code": "insufficient_scope", "message": "storage:logs:read is missing"},
                    }
                ),
                "",
            ),
            "insufficient_scope",
        ),
        (
            CliResult(
                3,
                json.dumps({"ok": False, "error": {"code": "auth_required", "message": "not signed in"}}),
                "",
            ),
            "not signed in",
        ),
        (CliResult(-1, "", "", timed_out=True), "timed out"),
    ],
)
async def test_a_failing_read_is_ok_false_with_the_normalised_reason(result: CliResult, needle: str) -> None:
    response = await post(app_with(dynatrace(OneShotRunner(result))), request(connector()))
    body = response.json()
    assert response.status_code == 200 and body["ok"] is False
    assert needle in body["message"] and "Dynatrace" in body["message"]
    assert len(body["message"]) <= 300


async def test_a_secret_that_leaks_into_an_error_message_is_redacted(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TEST_CT_TOKEN", SECRET)
    leaky = CliResult(
        1, json.dumps({"ok": False, "error": {"code": "query_error", "message": f"bad header {SECRET}"}}), ""
    )
    app = app_with(DynatraceAdapter(Dynatrace(), runner=OneShotRunner(leaky), resolver=lambda ref: SECRET))
    response = await post(app, request(connector()))
    assert response.json()["ok"] is False and SECRET not in response.text


async def test_an_unreadable_secret_reference_is_a_clear_failure_not_a_crash() -> None:
    def broken(ref: str) -> str:
        raise ValueError("boom")

    adapter = DynatraceAdapter(Dynatrace(), runner=OneShotRunner(ok([])), resolver=broken)
    response = await post(app_with(adapter), request(connector()))
    assert response.status_code == 200 and response.json()["ok"] is False


async def test_an_unknown_vendor_says_there_is_no_adapter() -> None:
    response = await post(app_with(), request(connector(vendor="splunk")))
    body = response.json()
    assert body["ok"] is False and body["message"] == "no adapter for vendor splunk"


async def test_without_a_vendor_the_adapter_is_found_by_the_exact_tool_name() -> None:
    runner = OneShotRunner(ok([{"x": 1}]))
    adapter = dynatrace(runner)
    adapter.tool = "Dynatrace Logs"
    conn = connector()
    del conn["vendor"]
    assert (await post(app_with(adapter), request(conn))).json()["ok"] is True
    missing = await post(app_with(), request(conn))
    assert missing.json()["message"] == "no adapter for tool Dynatrace Logs"


async def test_an_apm_connector_without_log_search_probes_with_a_read_it_has() -> None:
    runner = OneShotRunner(ok([{"event.name": "High failure rate"}]))
    conn = connector(tool="Dynatrace APM", capabilities=["get_trace", "list_problems"])
    body = (await post(app_with(dynatrace(runner)), request(conn))).json()
    assert body["ok"] is True and "dt.davis.problems" in runner.calls[0]["stdin"]


async def test_a_connector_with_no_probeable_read_says_so() -> None:
    conn = connector(capabilities=["get_trace"])
    body = (await post(app_with(dynatrace(OneShotRunner(ok([])))), request(conn))).json()
    assert body["ok"] is False and "no read to test" in body["message"]


async def test_the_fake_adapter_supports_the_probe_too() -> None:
    adapter = FakeAdapter("Splunk", {"search_logs": [[{"a": 1}, {"a": 2}]]})
    adapter.vendor = "splunk"
    body = (await post(app_with(adapter), request(connector(tool="Splunk", vendor="splunk")))).json()
    assert body["ok"] is True and body["rows"] == 2


async def test_an_invalid_body_is_rejected_like_any_other_contract_violation() -> None:
    response = await post(app_with(), {"version": "flowark/v2", "runId": "x", "connector": connector()})
    assert response.status_code == 422


async def test_an_unexpected_adapter_failure_is_still_a_200_with_ok_false() -> None:
    class Exploding(FakeAdapter):
        async def execute(self, request: Any) -> Any:
            raise RuntimeError("kaboom with details")

    adapter = Exploding("Splunk")
    adapter.vendor = "splunk"
    response = await post(app_with(adapter), request(connector(tool="Splunk", vendor="splunk")))
    assert response.status_code == 200 and response.json()["ok"] is False
    assert "kaboom" not in response.text


# ---- with a query: Attributes & Tools -> Check all systems ------------------------------------------------------

QUERY = 'fetch logs | filter k8s.deployment.name == "payment-api"'


async def test_a_given_query_is_run_as_it_is_in_place_of_the_probe() -> None:
    runner = OneShotRunner(ok([{"content": "paid"}]))
    response = await post(app_with(dynatrace(runner)), {**request(connector()), "query": QUERY})
    body = response.json()
    assert body["ok"] is True and body["rows"] == 1 and body["matches"] >= 1
    assert "found" in body["message"] and "nothing" not in body["message"]
    assert QUERY in runner.calls[0]["stdin"] and "fetch logs | limit 1" != runner.calls[0]["stdin"]
    assert "paid" not in response.text  # counts only: no record ever leaves


async def test_a_query_that_matches_nothing_is_a_read_that_worked_and_found_nothing() -> None:
    runner = OneShotRunner(ok([]))
    body = (await post(app_with(dynatrace(runner)), {**request(connector()), "query": QUERY})).json()
    assert body["ok"] is True and body["rows"] == 0 and body["matches"] == 0
    assert "found nothing" in body["message"]


async def test_a_query_needs_a_connection_that_may_search_logs() -> None:
    runner = OneShotRunner(ok([{"content": "x"}]))
    conn = connector(capabilities=["list_problems"])
    body = (await post(app_with(dynatrace(runner)), {**request(conn), "query": QUERY})).json()
    assert body["ok"] is False and "not allowed" in body["message"]
    assert runner.calls == []


async def test_a_query_the_tool_rejects_says_why() -> None:
    failed = CliResult(
        1,
        json.dumps({"ok": False, "error": {"code": "invalid_query", "message": "unknown field k8s.deploy"}}),
        "",
    )
    body = (
        await post(app_with(dynatrace(OneShotRunner(failed))), {**request(connector()), "query": QUERY})
    ).json()
    assert body["ok"] is False and body.get("matches") is None and "unknown field" in body["message"]


async def test_the_match_count_of_the_tool_is_passed_on_when_it_gives_one() -> None:
    adapter = FakeAdapter("Splunk", {"search_logs": [{"rows": [{"a": 1}], "count": 42}]})
    adapter.vendor = "splunk"
    conn = connector(tool="Splunk", vendor="splunk")
    body = (await post(app_with(adapter), {**request(conn), "query": "index=pay"})).json()
    assert body["ok"] is True and body["rows"] == 1 and body["matches"] == 42
    assert "found 42 records" in body["message"]
    assert adapter.requests[0].query == "index=pay" and adapter.requests[0].maxRows == 1
