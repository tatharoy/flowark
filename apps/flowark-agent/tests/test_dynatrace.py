"""The Dynatrace adapter against a scripted CLI runner: what it asks dtctl, how it reads the answer, how it fails."""

from __future__ import annotations

import json
import sys
from typing import Any

import pytest

from flowark_agent.adapters import AdapterHub, AdapterRegistry, build_registry
from flowark_agent.adapters.cli import CliResult, SubprocessCliRunner
from flowark_agent.adapters.dynatrace import ALLOWED_COMMANDS, DynatraceAdapter
from flowark_agent.config import AgentConfig, Dynatrace, Settings
from flowark_agent.contracts.adapter_schema import AdapterRequest
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.runlog import RunLogger
from flowark_agent.secrets import SecretError, resolve_secret

WINDOW = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}
CONNECTOR = Connector.model_validate(
    {
        "tool": "Dynatrace",
        "vendor": "dynatrace",
        "transport": "cli",
        "capabilities": [
            "search_logs",
            "get_trace",
            "list_problems",
            "service_health",
            "get_dashboard",
            "run_panel_query",
        ],
        "secretRef": "env:TEST_DT_TOKEN",
    }
)


class ScriptedRunner:
    def __init__(self, *results: CliResult) -> None:
        self.results = list(results)
        self.calls: list[dict[str, Any]] = []

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        self.calls.append({"argv": argv, "env": env, "stdin": stdin, "timeout": timeout})
        return self.results.pop(0) if len(self.results) > 1 else self.results[0]


def ok(records: list[dict[str, Any]], **context: Any) -> CliResult:
    return CliResult(
        0, json.dumps({"ok": True, "result": {"kind": "records", "records": records}, "context": context}), ""
    )


def failed(code: str, message: str, returncode: int) -> CliResult:
    return CliResult(returncode, json.dumps({"ok": False, "error": {"code": code, "message": message}}), "")


def request(operation: str, **fields: Any) -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "run-1",
            "stepId": "s1",
            "operation": operation,
            "tool": "Dynatrace",
            "window": WINDOW,
            **fields,
        }
    )


def adapter(runner: ScriptedRunner, token: str = "dt0s16.secret") -> DynatraceAdapter:
    settings = Dynatrace(environment_url="https://abc12345.apps.dynatrace.com", config_file="/etc/dtctl.yaml")
    base = DynatraceAdapter(settings, runner=runner, resolver=lambda ref: token)
    bound = base.for_connector(CONNECTOR)
    assert isinstance(bound, DynatraceAdapter)
    return bound


async def test_search_logs_runs_flowarks_dql_as_it_is_on_stdin() -> None:
    runner = ScriptedRunner(ok([{"content": "boom", "loglevel": "ERROR"}], total=1))
    dql = 'fetch logs | filter contains(content, "ord-1") | limit 50'
    result = await adapter(runner).execute(request("search_logs", query=dql))
    call = runner.calls[0]
    assert call["stdin"] == dql
    assert call["argv"][:4] == ["dtctl", "query", "-f", "-"]
    assert "--spill=never" in call["argv"]  # a large result stays in the answer
    assert "-A" in call["argv"] and "json" in call["argv"]
    assert call["argv"][call["argv"].index("--default-timeframe-start") + 1] == "2026-11-05T09:00:00Z"
    assert result.error is None and result.rows == [{"content": "boom", "loglevel": "ERROR"}]
    assert result.transport.value == "cli" and result.truncated is False


async def test_the_token_reaches_the_process_only_as_an_environment_variable() -> None:
    runner = ScriptedRunner(ok([]))
    await adapter(runner).execute(request("search_logs", query="fetch logs"))
    call = runner.calls[0]
    assert call["env"]["DT_API_TOKEN"] == "dt0s16.secret"
    assert call["env"]["DT_ENVIRONMENT_URL"] == "https://abc12345.apps.dynatrace.com"
    assert call["env"]["DTCTL_CONFIG"] == "/etc/dtctl.yaml"
    assert "dt0s16.secret" not in " ".join(call["argv"]) and "dt0s16.secret" not in (call["stdin"] or "")


async def test_a_missing_or_unreadable_secret_reference_is_unauthorized_without_running_anything() -> None:
    runner = ScriptedRunner(ok([]))
    bare = DynatraceAdapter(Dynatrace(), runner=runner)
    unbound = await bare.execute(request("search_logs", query="fetch logs"))
    assert unbound.error is not None and unbound.error.code.value == "unauthorized"

    def broken(ref: str) -> str:
        raise SecretError("secret reference env:X is not set")

    settings = Dynatrace()
    bound = DynatraceAdapter(settings, runner=runner, resolver=broken).for_connector(CONNECTOR)
    result = await bound.execute(request("search_logs", query="fetch logs"))
    assert result.error is not None and result.error.code.value == "unauthorized"
    assert runner.calls == []


async def test_get_trace_builds_a_fixed_template_and_rejects_a_bad_id() -> None:
    runner = ScriptedRunner(ok([{"span.name": "POST /pay"}]))
    result = await adapter(runner).execute(request("get_trace", traceId="4bf92f3577b34da6"))
    assert 'trace.id == "4bf92f3577b34da6"' in runner.calls[0]["stdin"]
    assert result.error is None
    bad = await adapter(runner).execute(request("get_trace", traceId='x" | delete'))
    assert bad.error is not None and bad.error.code.value == "invalid_result"
    assert len(runner.calls) == 1


async def test_list_problems_and_service_health_use_templates() -> None:
    runner = ScriptedRunner(
        ok([{"event.name": "High failure rate"}]), ok([{"service.name": "payment", "failed": 3}])
    )
    problems = await adapter(runner).execute(request("list_problems", services=["payment"]))
    assert "dt.davis.problems" in runner.calls[0]["stdin"] and problems.error is None
    health = await adapter(runner).execute(request("service_health", services=["payment", "orders"]))
    assert 'array("payment", "orders")' in runner.calls[1]["stdin"] and health.rows == [
        {"service.name": "payment", "failed": 3}
    ]
    bad = await adapter(runner).execute(request("service_health", services=['a") | fetch logs ("']))
    assert bad.error is not None and bad.error.code.value == "invalid_result"


async def test_get_dashboard_returns_the_panels_that_carry_a_query() -> None:
    document = {
        "ok": True,
        "result": {
            "content": {
                "tiles": {
                    "1": {"title": "Lag", "query": "timeseries lag=avg(kafka.lag)"},
                    "2": {"title": "Note", "type": "markdown"},
                }
            }
        },
    }
    runner = ScriptedRunner(CliResult(0, json.dumps(document), ""))
    result = await adapter(runner).execute(request("get_dashboard", dashboardRef="abc-123"))
    assert runner.calls[0]["argv"][:4] == ["dtctl", "get", "dashboard", "abc-123"]
    assert result.rows == [{"panel": "Lag", "query": "timeseries lag=avg(kafka.lag)"}]
    bad = await adapter(runner).execute(request("get_dashboard", dashboardRef="a b; rm -rf /"))
    assert bad.error is not None and bad.error.code.value == "invalid_result"


async def test_run_panel_query_runs_the_panels_own_dql() -> None:
    runner = ScriptedRunner(ok([{"lag": 4200}]))
    result = await adapter(runner).execute(
        request("run_panel_query", query="timeseries lag=avg(kafka.lag)", panel="Lag")
    )
    assert runner.calls[0]["stdin"] == "timeseries lag=avg(kafka.lag)" and result.rows == [{"lag": 4200}]


async def test_rows_are_capped_and_marked_truncated() -> None:
    runner = ScriptedRunner(ok([{"n": i} for i in range(10)], truncated=True, total=500))
    result = await adapter(runner).execute(request("search_logs", query="fetch logs", maxRows=3))
    assert len(result.rows or []) == 3 and result.truncated is True and result.count == 500


@pytest.mark.parametrize(
    ("run", "code", "retryable"),
    [
        (failed("auth_required", "not signed in", 3), "unauthorized", False),
        (failed("insufficient_scope", "storage:logs:read missing", 5), "unauthorized", False),
        (CliResult(1, "", "HTTP 429 Too Many Requests"), "rate_limited", True),
        (CliResult(1, "", "HTTP 503 service unavailable"), "unavailable", True),
        (CliResult(-1, "", "", timed_out=True), "timeout", True),
        (failed("query_error", "unknown function foo", 2), "other", False),
        (CliResult(0, "this is not json", ""), "invalid_result", False),
    ],
)
async def test_failures_are_normalised(run: CliResult, code: str, retryable: bool) -> None:
    result = await adapter(ScriptedRunner(run)).execute(request("search_logs", query="fetch logs"))
    assert result.error is not None and result.error.code.value == code
    assert bool(result.error.retryable) is retryable
    assert "dt0s16.secret" not in result.error.message


def test_the_allowlist_only_knows_reads() -> None:
    ALLOWED_COMMANDS.check("query")
    ALLOWED_COMMANDS.check("get dashboard")
    for command in ("apply", "delete", "create", "edit", "exec", "get slos", "auth login"):
        with pytest.raises(PermissionError):
            ALLOWED_COMMANDS.check(command)


async def test_the_hub_binds_the_connector_so_the_secret_reference_is_used() -> None:
    runner = ScriptedRunner(ok([{"x": 1}]))
    registry = AdapterRegistry()
    registry.register(DynatraceAdapter(Dynatrace(), runner=runner, resolver=lambda ref: f"token-for-{ref}"))
    hub = AdapterHub(
        run_id="run-1",
        registry=registry,
        connectors=[CONNECTOR],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=5,
    )
    result = await hub.call(request("search_logs", query="fetch logs"))
    assert result.error is None
    assert runner.calls[0]["env"]["DT_API_TOKEN"] == "token-for-env:TEST_DT_TOKEN"


async def test_the_subprocess_runner_has_no_shell_a_time_limit_and_a_clean_environment(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SOME_OTHER_SECRET", "leak")
    runner = SubprocessCliRunner()
    code = "import os,sys;print(os.environ.get('DT_API_TOKEN'), os.environ.get('SOME_OTHER_SECRET'), sys.stdin.read())"
    done = await runner.run(
        [sys.executable, "-c", code], env={"DT_API_TOKEN": "t"}, stdin="query text", timeout=20
    )
    assert done.returncode == 0 and done.stdout.split() == ["t", "None", "query", "text"]
    slow = await runner.run(
        [sys.executable, "-c", "import time;time.sleep(30)"], env={}, stdin=None, timeout=0.5
    )
    assert slow.timed_out is True


def test_the_registry_builds_the_dynatrace_adapter_unless_disabled() -> None:
    assert build_registry(Settings()).get("Dynatrace") is not None
    off = Settings(agent=AgentConfig(dynatrace=Dynatrace(enabled=False)))
    assert build_registry(off).get("Dynatrace") is None


def test_secret_references(tmp_path: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TEST_REF", "abc")
    assert resolve_secret("env:TEST_REF") == "abc"
    file = tmp_path / "token"
    file.write_text("from-file\n", encoding="utf-8")
    assert resolve_secret(f"file:{file}") == "from-file"
    for bad in ("env:NOT_SET_ANYWHERE", f"file:{tmp_path / 'missing'}", "vault:secret/x", "plain"):
        with pytest.raises(SecretError):
            resolve_secret(bad)


class RecordedCli:
    """dtctl replayed from recordings: the DQL on stdin picks the recorded rows, wrapped in dtctl's agent-mode envelope."""

    def __init__(self, recordings: list[dict[str, Any]]) -> None:
        self.by_query = {r["query"]: r["result"] for r in recordings if "query" in r}
        self.queries: list[str] = []

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        assert argv[:2] == ["dtctl", "query"] and env["DT_API_TOKEN"] == "tok"
        self.queries.append(stdin or "")
        return ok(self.by_query.get(stdin or "", []))


async def test_the_whole_run_through_dtctl_output_for_the_order_that_failed_at_payment() -> None:
    """End to end: Flowark's queries are run by the Dynatrace adapter, dtctl's JSON becomes findings and the answer."""
    from evals.runner import (  # noqa: PLC0415
        EVALS,  # noqa: PLC0415
        _script,
        base_tools,
        load_case,
    )
    from flowark_agent.harness import connectors, run_offline, run_request  # noqa: PLC0415
    from flowark_agent.llm import FakeModel  # noqa: PLC0415

    case = load_case(EVALS / "cases" / "order-failed-at-payment.json")
    tools = json.loads(
        json.dumps(base_tools()).replace('"Splunk"', '"Dynatrace"').replace('"Datadog"', '"Dynatrace"')
    )
    recordings = [r for r in case["recordings"] if "query" in r]
    conn = connectors(("Dynatrace", ["search_logs"]))
    for c in conn:
        c["secretRef"] = "env:EVAL_DT_TOKEN"
    request = run_request(case["question"], run_id="eval-dynatrace", connectors=conn)
    cli = RecordedCli(recordings)
    outcome = await run_offline(
        request=request,
        tool_responses=tools,
        model=FakeModel(_script(case["model"]), strict=False),
        adapters=[DynatraceAdapter(Dynatrace(), runner=cli, resolver=lambda ref: "tok")],
    )
    assert outcome.hub is not None and outcome.hub.reads == 3
    assert len(cli.queries) == 3 and all("correlationId" in q or "service" in q for q in cli.queries)
    assert outcome.row("Payment API")["status"] == "failed"
    assert outcome.row("Payment API")["confidence"] == "confirmed"
    assert "timeout" in outcome.row("Payment API")["reason"].lower()
    assert outcome.row("Customer API")["status"] == "not_reached"
    assert "Payment API" in outcome.answer["headline"]


def test_the_registry_picks_the_adapter_by_the_tools_vendor_not_its_name() -> None:
    registry = build_registry(Settings())
    for vendor in ("dynatrace", "Dynatrace"):
        assert registry.get("Prod Observability", vendor) is not None
    assert registry.get("Dynatrace") is not None  # no vendor: the exact tool name
    assert registry.get("Dynatrace Logs") is None  # a name alone is never guessed
    assert registry.get("Prod Observability", "grafana-loki") is None  # a vendor with no adapter yet


def test_the_classic_live_address_is_converted_to_the_platform_address() -> None:
    from flowark_agent.adapters.dynatrace import platform_url  # noqa: PLC0415

    assert platform_url("https://abc12345.live.dynatrace.com") == "https://abc12345.apps.dynatrace.com"
    assert platform_url("https://abc12345.apps.dynatrace.com") == "https://abc12345.apps.dynatrace.com"


async def test_compacted_rows_get_the_shared_constant_fields_back() -> None:
    envelope = {
        "ok": True,
        "result": {
            "kind": "records",
            "constant": {"service.name": "orders-db", "loglevel": "NONE"},
            "records": [{"content": "a"}, {"content": "b", "loglevel": "ERROR"}],
        },
        "context": {},
    }
    runner = ScriptedRunner(CliResult(0, json.dumps(envelope), ""))
    result = await adapter(runner).execute(request("search_logs", query="fetch logs"))
    assert result.rows == [
        {"service.name": "orders-db", "loglevel": "NONE", "content": "a"},
        {"service.name": "orders-db", "loglevel": "ERROR", "content": "b"},
    ]
