"""The Splunk adapter against a scripted CLI runner: what it asks `splunkctl`, which searches it refuses, how it reads the rows."""

from __future__ import annotations

import json
from typing import Any

import pytest

from flowark_agent.adapters import AdapterHub, AdapterRegistry, build_registry
from flowark_agent.adapters.cli import CliResult
from flowark_agent.adapters.splunk import ALLOWED_COMMANDS, SplunkAdapter, check_spl
from flowark_agent.config import AgentConfig, Settings, Splunk
from flowark_agent.contracts.adapter_schema import AdapterRequest
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.runlog import RunLogger
from flowark_agent.secrets import SecretError

WINDOW = {"from": "2026-12-04T00:00:00Z", "to": "2026-12-04T03:00:00Z"}
CONNECTOR = Connector.model_validate(
    {
        "tool": "Splunk",
        "vendor": "splunk",
        "transport": "cli",
        "capabilities": ["search_logs", "list_problems", "get_dashboard", "run_panel_query"],
        "secretRef": "env:TEST_SPLUNK_TOKEN",
    }
)


def resolver(ref: str) -> str:
    if ref != "env:TEST_SPLUNK_TOKEN":
        raise SecretError(f"{ref} is not set")
    return "splunk-token-value"


class ScriptedRunner:
    def __init__(self, *results: CliResult) -> None:
        self.results = list(results)
        self.calls: list[dict[str, Any]] = []

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        self.calls.append({"argv": argv, "env": env, "stdin": stdin, "timeout": timeout})
        return self.results.pop(0) if len(self.results) > 1 else self.results[0]


def rows(data: Any) -> CliResult:
    return CliResult(0, json.dumps(data), "")


def adapter(runner: ScriptedRunner, **settings: Any) -> SplunkAdapter:
    return SplunkAdapter(
        Splunk(url="https://splunk.example:8089", **settings), runner=runner, resolver=resolver
    ).for_connector(CONNECTOR)  # type: ignore[return-value]


def request(operation: str, **fields: Any) -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "11111111-1111-4111-8111-111111111111",
            "stepId": "s1",
            "operation": operation,
            "tool": "Splunk",
            "window": WINDOW,
            **fields,
        }
    )


JSON_RAW = json.dumps(
    {
        "@timestamp": "2026-12-04T00:41:12Z",
        "message": "Cannot fulfil order ORD-1: quantity 25 exceeds warehouse limit 20",
        "level": "ERROR",
        "correlationId": "gen-1-order",
        "trace_id": "51c28fc1dab713021b89eb21193ca1b0",
        "service": "fulfillment-worker",
        "kubernetes.pod": "fw-1",
    }
)
EVENT = {
    "_bkt": "shopflark~8~X",
    "_cd": "8:2103",
    "_indextime": "1796344872",
    "_raw": JSON_RAW,
    "_serial": "0",
    "_si": ["a", "shopflark"],
    "_sourcetype": "_json",
    "_subsecond": ".112",
    "_time": "2026-12-04 00:41:12.112 GMT",
    "correlationId": "gen-1-order",
    "host": "h",
    "index": "shopflark",
    "linecount": "1",
    "source": "fulfillment-worker",
    "sourcetype": "_json",
    "splunk_server": "x",
}


async def test_shouldSearchWithFlowarksQueryTheTimeParametersAndTheTokenInTheEnvironment() -> None:
    runner = ScriptedRunner(rows([EVENT]))
    result = await adapter(runner).execute(
        request("search_logs", query='index="shopflark" correlationId="gen-1-order"')
    )
    call = runner.calls[0]
    argv = call["argv"]
    assert argv[0] == "splunkctl"
    assert argv[argv.index("search") : argv.index("search") + 2] == ["search", "export"]
    assert 'search index="shopflark" correlationId="gen-1-order"' in argv  # "search" is added to a bare query
    assert "earliest_time=2026-12-04T00:00:00Z" in argv and "latest_time=2026-12-04T03:00:00Z" in argv
    assert argv[argv.index("--maxout") + 1] == "50"
    assert argv[argv.index("--output") + 1] == "json"
    assert call["env"]["SPLUNKCTL_TOKEN"] == "splunk-token-value"
    assert call["env"]["SPLUNKCTL_HOST"] == "https://splunk.example:8089"
    assert "splunk-token-value" not in " ".join(argv)
    assert "--insecure" not in argv
    assert result.error is None


async def test_shouldKeepAQueryThatAlreadyStartsWithSearchOrAPipe() -> None:
    runner = ScriptedRunner(rows([]))
    await adapter(runner).execute(request("search_logs", query='search index="a" x="y"'))
    await adapter(runner).execute(request("search_logs", query="| makeresults count=1"))
    queries = [c["argv"][c["argv"].index("export") + 1] for c in runner.calls]
    assert queries == ['search index="a" x="y"', "| makeresults count=1"]


async def test_shouldSkipTlsVerificationOnlyWhenTheSettingSaysSo() -> None:
    runner = ScriptedRunner(rows([]))
    await adapter(runner, insecure=True).execute(request("search_logs", query="index=a"))
    assert "--insecure" in runner.calls[0]["argv"]


async def test_shouldReshapeALogEventIntoOneFlatRowFromItsJsonText() -> None:
    result = await adapter(ScriptedRunner(rows([EVENT]))).execute(request("search_logs", query="index=a"))
    row = (result.rows or [])[0]
    assert row["message"].startswith("Cannot fulfil order ORD-1")
    assert row["level"] == "ERROR"
    assert row["correlationId"] == "gen-1-order"
    assert row["trace_id"] == "51c28fc1dab713021b89eb21193ca1b0"
    assert row["service"] == "fulfillment-worker"
    assert row["kubernetes.pod"] == "fw-1"
    assert row["_time"] == "2026-12-04T00:41:12.112Z"
    for noise in ("_bkt", "_cd", "_serial", "_si", "_indextime", "splunk_server", "_raw", "linecount"):
        assert noise not in row


async def test_shouldKeepPlainTextAsTheMessageAndNeverLetTheTextOverrideAFieldSplunkExtracted() -> None:
    plain = {"_raw": "2026-12-04 01:18 UTC LOG: connection authorized", "_time": "t", "source": "orders-db"}
    mixed = {**EVENT, "level": "WARN"}
    result = await adapter(ScriptedRunner(rows([plain, mixed]))).execute(
        request("search_logs", query="index=a")
    )
    first, second = result.rows or []
    assert first["message"] == "2026-12-04 01:18 UTC LOG: connection authorized"
    assert second["level"] == "WARN"  # the field the search returned wins over the one in the text


async def test_shouldReportTruncationWhenTheRowLimitIsReached() -> None:
    events = [{"_raw": f"line {i}", "_time": "t"} for i in range(3)]
    result = await adapter(ScriptedRunner(rows(events)), max_rows=3).execute(
        request("search_logs", query="index=a")
    )
    assert len(result.rows or []) == 3
    assert result.truncated is True
    few = await adapter(ScriptedRunner(rows(events[:2])), max_rows=3).execute(
        request("search_logs", query="index=a")
    )
    assert few.truncated is False


async def test_shouldNeedAQuery() -> None:
    runner = ScriptedRunner(rows([]))
    result = await adapter(runner).execute(request("search_logs"))
    assert result.error is not None and result.error.code.value == "invalid_result"
    assert runner.calls == []


@pytest.mark.parametrize(
    "spl",
    [
        "index=a | outputlookup bad.csv",
        "index=a | collect index=summary",
        "index=a | delete",
        "index=a | sendemail to=x@y.z",
        "index=a | script python x",
        "index=a | OUTPUTCSV x",
        "index=a | rest /services/server/info | outputlookup x",
        "index=a [ search index=b | delete ]",
        "index=a | run my_command",
        "index=a | mcollect index=m",
        "index=a |dump basefilename=x",
        "index=a | totally_unknown_command",
    ],
)
async def test_shouldRefuseASearchThatCouldWriteOrRunACommand(spl: str) -> None:
    runner = ScriptedRunner(rows([]))
    result = await adapter(runner).execute(request("search_logs", query=spl))
    assert result.error is not None and result.error.code.value == "not_allowed"
    assert runner.calls == []


def test_shouldAcceptTheReadingCommandsFlowarkQueriesUse() -> None:
    for spl in (
        'search index="shopflark" correlationId="x" | head 20',
        "index=a | stats count by service | sort - count | table service count",
        'index=a | rex field=_raw "id=(?<id>\\d+)" | where isnotnull(id) | eval n=len(id) | fields - _raw',
        "index=a | timechart span=1m count by level | fillnull value=0",
        'index=a | where like(message, "%a|b%")',  # a pipe inside a string is not a command
        "| makeresults count=1",
        "index=a | append [ search index=b | head 1 ] | dedup service",
        "| tstats count where index=a by host",
    ):
        check_spl(spl)


async def test_shouldNotTreatAPipeInsideQuotesAsACommand() -> None:
    runner = ScriptedRunner(rows([]))
    result = await adapter(runner).execute(
        request("search_logs", query='index=a message="delete | outputlookup" | head 1')
    )
    assert result.error is None


async def test_shouldListFiredAlertsAsProblemsAndSkipTheTotalRow() -> None:
    data = [
        {"name": "-", "triggered_alert_count": 4},
        {"name": "Order failures", "triggered_alert_count": 3, "savedsearch_name": "Order failures"},
        {"name": "Quiet", "triggered_alert_count": 0},
    ]
    runner = ScriptedRunner(rows(data))
    result = await adapter(runner).execute(request("list_problems"))
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("fired-alert") : argv.index("fired-alert") + 2] == ["fired-alert", "list"]
    assert "--read-only" in argv
    assert [r["event.name"] for r in result.rows or []] == ["Order failures"]
    assert (result.rows or [])[0]["count"] == 3


CLASSIC = """<dashboard>
  <label>Orders</label>
  <row>
    <panel>
      <title>Errors</title>
      <chart>
        <search><query>index=shopflark level=ERROR service=$service$ | timechart count</query></search>
      </chart>
    </panel>
    <panel>
      <html><p>no search here</p></html>
    </panel>
    <panel>
      <single>
        <title>Orders</title>
        <search><query>index=shopflark | stats count</query></search>
      </single>
    </panel>
  </row>
</dashboard>"""
STUDIO = (
    '<dashboard version="2"><label>Studio</label><definition><![CDATA['
    + json.dumps(
        {
            "dataSources": {
                "ds_a": {
                    "type": "ds.search",
                    "options": {"query": "index=shopflark | stats count by service"},
                },
                "ds_b": {"type": "ds.chain", "options": {"extend": "ds_a", "query": "| head 3"}},
            },
            "visualizations": {
                "viz_1": {"type": "splunk.table", "title": "By service", "dataSources": {"primary": "ds_a"}},
                "viz_2": {"type": "splunk.table", "title": "Chained", "dataSources": {"primary": "ds_b"}},
            },
        }
    )
    + "]]></definition></dashboard>"
)


async def test_shouldReadAClassicDashboardAsPanelsWithTheirSearches() -> None:
    runner = ScriptedRunner(rows([{"name": "orders", "eai:data": CLASSIC}]))
    result = await adapter(runner).execute(request("get_dashboard", dashboardRef="orders"))
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("dashboard") : argv.index("dashboard") + 3] == ["dashboard", "show", "orders"]
    assert "--read-only" in argv
    assert [(r["panel"], r["query"]) for r in result.rows or []] == [
        ("Errors", "index=shopflark level=ERROR service=$service$ | timechart count"),
        ("Orders", "index=shopflark | stats count"),
    ]


async def test_shouldReadADashboardStudioDefinitionAndSkipChainedSearches() -> None:
    result = await adapter(ScriptedRunner(rows([{"name": "s", "eai:data": STUDIO}]))).execute(
        request("get_dashboard", dashboardRef="s")
    )
    assert [(r["panel"], r["query"]) for r in result.rows or []] == [
        ("By service", "index=shopflark | stats count by service")
    ]


async def test_shouldRefuseADashboardDocumentThatDeclaresEntities() -> None:
    evil = '<?xml version="1.0"?><!DOCTYPE d [<!ENTITY a "aaaa">]><dashboard><row><panel><title>&a;</title></panel></row></dashboard>'
    result = await adapter(ScriptedRunner(rows([{"name": "x", "eai:data": evil}]))).execute(
        request("get_dashboard", dashboardRef="x")
    )
    assert result.error is not None and result.error.code.value == "invalid_result"


async def test_shouldRefuseABadDashboardName() -> None:
    runner = ScriptedRunner(rows([]))
    result = await adapter(runner).execute(request("get_dashboard", dashboardRef="a b; rm"))
    assert result.error is not None and result.error.code.value == "invalid_result"
    assert runner.calls == []


async def test_shouldRunAPanelSearchWithTheServiceFilledInAndKeepTheNumbers() -> None:
    data = [{"_time": "t1", "count": "3"}, {"_time": "t2", "count": "5"}]
    runner = ScriptedRunner(rows(data))
    result = await adapter(runner).execute(
        request(
            "run_panel_query",
            query="index=shopflark service=$service$ | timechart count",
            variables={"service": "order-gateway"},
        )
    )
    export = runner.calls[0]["argv"][runner.calls[0]["argv"].index("export") + 1]
    assert export == "search index=shopflark service=order-gateway | timechart count"
    assert (result.rows or [])[0]["count"] == "3"
    bad = await adapter(ScriptedRunner(rows([]))).execute(
        request("run_panel_query", query="index=a service=$service$", variables={"service": 'x" | delete'})
    )
    assert bad.error is not None


def test_shouldAllowOnlyTheFourReadCommands() -> None:
    for command in ("search export", "dashboard show", "fired-alert list"):
        ALLOWED_COMMANDS.check(command)
    for command in (
        "dashboard add",
        "dashboard remove",
        "kv",
        "raw",
        "credential",
        "role",
        "saved-search add",
    ):
        with pytest.raises(PermissionError):
            ALLOWED_COMMANDS.check(command)


def test_shouldNotOfferTracesOrServiceHealth() -> None:
    assert SplunkAdapter.supports == {"search_logs", "list_problems", "get_dashboard", "run_panel_query"}


@pytest.mark.parametrize(
    ("stderr", "returncode", "code", "retryable"),
    [
        (
            '{"error":"splunk error 403 (AUTH_ERROR): no permission","code":"AUTH_ERROR"}',
            4,
            "unauthorized",
            False,
        ),
        ('{"error":"splunk error 401","code":"AUTH_ERROR"}', 4, "unauthorized", False),
        (
            '{"error":"connection error: dial tcp: connection refused","code":"CONNECTION_ERROR"}',
            5,
            "unavailable",
            True,
        ),
        (
            '{"error":"connection error: tls: failed to verify certificate: x509: certificate signed by unknown authority","code":"CONNECTION_ERROR"}',
            5,
            "other",
            False,
        ),
        ('{"error":"splunk error 429 too many requests","code":"HTTP_ERROR"}', 1, "rate_limited", True),
        ('{"error":"splunk error 503 service unavailable","code":"HTTP_ERROR"}', 1, "unavailable", True),
        ('{"error":"Could not find object id=x","code":"NOT_FOUND"}', 3, "other", False),
    ],
)
async def test_shouldNameWhyAReadFailed(stderr: str, returncode: int, code: str, retryable: bool) -> None:
    result = await adapter(ScriptedRunner(CliResult(returncode, "", stderr))).execute(
        request("search_logs", query="index=a")
    )
    assert result.error is not None
    assert (result.error.code.value, result.error.retryable) == (code, retryable)
    assert "splunk-token-value" not in result.error.message


async def test_shouldSayHowToFixATlsFailure() -> None:
    err = '{"error":"tls: failed to verify certificate: x509: certificate signed by unknown authority","code":"CONNECTION_ERROR"}'
    result = await adapter(ScriptedRunner(CliResult(5, "", err))).execute(
        request("search_logs", query="index=a")
    )
    assert result.error is not None and "agent.splunk.insecure" in result.error.message


async def test_shouldReportATimeoutAndNotValidJson() -> None:
    timed = await adapter(ScriptedRunner(CliResult(-1, "", "", timed_out=True))).execute(
        request("search_logs", query="index=a")
    )
    assert timed.error is not None and timed.error.code.value == "timeout" and timed.error.retryable
    bad = await adapter(ScriptedRunner(CliResult(0, "not json", ""))).execute(
        request("search_logs", query="index=a")
    )
    assert bad.error is not None and bad.error.code.value == "invalid_result"
    notarray = await adapter(ScriptedRunner(CliResult(0, '{"a": 1}', ""))).execute(
        request("search_logs", query="index=a")
    )
    assert notarray.error is not None and notarray.error.code.value == "invalid_result"


async def test_shouldRefuseToReadWithoutASecretReferenceOrAUrl() -> None:
    bare = SplunkAdapter(Splunk(url="https://s:8089"), runner=ScriptedRunner(rows([])), resolver=resolver)
    assert (await bare.execute(request("search_logs", query="index=a"))).error is not None
    nourl = SplunkAdapter(Splunk(), runner=ScriptedRunner(rows([])), resolver=resolver).for_connector(
        CONNECTOR
    )
    result = await nourl.execute(request("search_logs", query="index=a"))
    assert result.error is not None and "url" in result.error.message.lower()


def test_shouldRegisterTheSplunkAdapterWhenEnabled() -> None:
    assert isinstance(build_registry(Settings()).get("Anything", "splunk"), SplunkAdapter)
    off = Settings(agent=AgentConfig(splunk=Splunk(enabled=False)))
    assert build_registry(off).get("Anything", "splunk") is None


async def test_shouldBeChosenByTheHubFromTheToolsVendor() -> None:
    runner = ScriptedRunner(rows([EVENT]))
    registry = AdapterRegistry()
    registry.register(SplunkAdapter(Splunk(url="https://s:8089"), runner=runner, resolver=resolver))
    hub = AdapterHub(
        run_id="11111111-1111-4111-8111-111111111111",
        registry=registry,
        connectors=[CONNECTOR.model_copy(update={"tool": "Splunk Prod"})],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=10,
    )
    result = await hub.call(
        request("search_logs", query="index=a").model_copy(update={"tool": "Splunk Prod"})
    )
    assert result.error is None
    assert runner.calls[0]["env"]["SPLUNKCTL_TOKEN"] == "splunk-token-value"


async def test_shouldCarryAnExperimentalNoteThatTheHubCollectsOncePerRun() -> None:
    assert "experimental" in (SplunkAdapter.experimental or "") and "GA" in (SplunkAdapter.experimental or "")
    runner = ScriptedRunner(rows([EVENT]))
    registry = AdapterRegistry()
    registry.register(SplunkAdapter(Splunk(url="https://s:8089"), runner=runner, resolver=resolver))
    hub = AdapterHub(
        run_id="11111111-1111-4111-8111-111111111111",
        registry=registry,
        connectors=[CONNECTOR],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=10,
    )
    await hub.call(request("search_logs", query="index=a"))
    await hub.call(request("search_logs", query="index=b"))
    assert hub.experimental == [SplunkAdapter.experimental]


async def test_shouldWriteTheEventTimeAsIsoUtcSoTheTextOfARowStartsWithATimeNotWithGmt() -> None:
    result = await adapter(
        ScriptedRunner(rows([EVENT, {"_raw": "x", "_time": "some other format"}]))
    ).execute(request("search_logs", query="index=a"))
    first, second = result.rows or []
    assert first["_time"] == "2026-12-04T00:41:12.112Z"
    assert second["_time"] == "some other format"


async def test_shouldReadNullAsASearchThatFoundNothing() -> None:
    result = await adapter(ScriptedRunner(CliResult(0, "null\n", ""))).execute(
        request("search_logs", query="index=a")
    )
    assert result.error is None and result.rows == [] and result.count == 0
