"""The Datadog adapter against a scripted CLI runner: what it asks `pup`, how it reads the answer, how it fails."""

from __future__ import annotations

import json
from typing import Any

import pytest

from flowark_agent.adapters import AdapterHub, AdapterRegistry, build_registry
from flowark_agent.adapters.cli import CliResult
from flowark_agent.adapters.datadog import ALLOWED_COMMANDS, DatadogAdapter
from flowark_agent.config import AgentConfig, Datadog, Settings
from flowark_agent.contracts.adapter_schema import AdapterRequest
from flowark_agent.contracts.common_schema import Connector
from flowark_agent.reduce_signals import dashboard_ref
from flowark_agent.runlog import RunLogger

WINDOW = {"from": "2026-12-03T09:00:00Z", "to": "2026-12-03T10:00:00Z"}
CONNECTOR = Connector.model_validate(
    {
        "tool": "Datadog",
        "vendor": "datadog",
        "transport": "cli",
        "capabilities": ["search_logs", "list_problems", "get_dashboard", "run_panel_query"],
        "secretRef": "env:TEST_DD_API",
    }
)
SECRETS = {"env:TEST_DD_API": "api-secret-value", "env:TEST_DD_APP": "app-secret-value"}


def resolver(ref: str) -> str:
    from flowark_agent.secrets import SecretError

    if ref not in SECRETS:
        raise SecretError(f"{ref} is not set")
    return SECRETS[ref]


class ScriptedRunner:
    def __init__(self, *results: CliResult) -> None:
        self.results = list(results)
        self.calls: list[dict[str, Any]] = []

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        self.calls.append({"argv": argv, "env": env, "stdin": stdin, "timeout": timeout})
        return self.results.pop(0) if len(self.results) > 1 else self.results[0]


def envelope(data: Any, **metadata: Any) -> CliResult:
    return CliResult(0, json.dumps({"status": "success", "data": data, "metadata": metadata}), "")


def log(
    message: str, *, status: str = "info", service: str = "order-gateway", **extra: Any
) -> dict[str, Any]:
    return {
        "id": "AAA",
        "type": "log",
        "attributes": {
            "message": message,
            "status": status,
            "service": service,
            "host": "minikube",
            "timestamp": "2026-12-03T09:30:00.000Z",
            "trace_id": "99c90a934df5cc39",
            "tags": ["env:local", "kube_namespace:shopflark", "container_id:abc"],
            "attributes": {
                "correlationId": "corr-1",
                "level": status.upper(),
                "kubernetes": {"pod": "gw-1", "namespace": "shopflark"},
                **extra,
            },
        },
    }


def adapter(runner: ScriptedRunner, **settings: Any) -> DatadogAdapter:
    return DatadogAdapter(
        Datadog(app_key_ref="env:TEST_DD_APP", **settings), runner=runner, resolver=resolver
    ).for_connector(CONNECTOR)  # type: ignore[return-value]


def request(operation: str, **fields: Any) -> AdapterRequest:
    return AdapterRequest.model_validate(
        {
            "version": "flowark/v1",
            "runId": "11111111-1111-4111-8111-111111111111",
            "stepId": "s1",
            "operation": operation,
            "tool": "Datadog",
            "window": WINDOW,
            **fields,
        }
    )


async def test_shouldSearchLogsWithTheQueryTheTimeWindowAndIndexedStorage() -> None:
    runner = ScriptedRunner(envelope([log("GET /api/orders -> 200")], count=1, truncated=False))
    result = await adapter(runner).execute(request("search_logs", query='correlationId:"corr-1"'))
    argv = runner.calls[0]["argv"]
    assert argv[0] == "pup"
    assert "--read-only" in argv
    assert argv[argv.index("logs") : argv.index("logs") + 2] == ["logs", "search"]
    assert '--query=correlationId:"corr-1"' in argv
    assert "--from=2026-12-03T09:00:00Z" in argv
    assert "--to=2026-12-03T10:00:00Z" in argv
    assert "--storage=indexes" in argv
    assert result.error is None
    assert result.count == 1


async def test_shouldKeepAQueryThatStartsWithADashFromBecomingAFlag() -> None:
    runner = ScriptedRunner(envelope([], count=0))
    await adapter(runner).execute(request("search_logs", query="--yes"))
    assert "--query=--yes" in runner.calls[0]["argv"]
    assert "--yes" not in runner.calls[0]["argv"]


async def test_shouldPassTheKeysInTheEnvironmentOnlyNeverInTheArguments() -> None:
    runner = ScriptedRunner(envelope([], count=0))
    await adapter(runner, site="datadoghq.eu").execute(request("search_logs", query="*"))
    call = runner.calls[0]
    assert call["env"]["DD_API_KEY"] == "api-secret-value"
    assert call["env"]["DD_APP_KEY"] == "app-secret-value"
    assert call["env"]["DD_SITE"] == "datadoghq.eu"
    assert "secret" not in " ".join(call["argv"])
    assert call["stdin"] is None


async def test_shouldFlattenALogLineIntoOneRowWithoutTheNoise() -> None:
    runner = ScriptedRunner(envelope([log("payment declined", status="error")], count=1))
    result = await adapter(runner).execute(request("search_logs", query="*"))
    row = (result.rows or [])[0]
    assert row["message"] == "payment declined"
    assert row["status"] == "error"
    assert row["service"] == "order-gateway"
    assert row["trace_id"] == "99c90a934df5cc39"
    assert row["correlationId"] == "corr-1"
    assert row["kubernetes.pod"] == "gw-1"
    assert row["timestamp"] == "2026-12-03T09:30:00.000Z"
    assert "tags" not in row
    assert "container_id:abc" not in json.dumps(row)


async def test_shouldReportTruncationAndCapTheRows() -> None:
    lines = [log(f"line {i}") for i in range(5)]
    runner = ScriptedRunner(envelope(lines, count=5, truncated=True))
    result = await adapter(runner, max_rows=3).execute(request("search_logs", query="*"))
    assert len(result.rows or []) == 3
    assert result.truncated is True


async def test_shouldAskForNoMoreThanTheRowLimitOfTheConnector() -> None:
    runner = ScriptedRunner(envelope([], count=0))
    await adapter(runner, max_rows=20).execute(request("search_logs", query="*", maxRows=500))
    assert "--limit=20" in runner.calls[0]["argv"]


async def test_shouldNeedAQueryToSearchLogs() -> None:
    runner = ScriptedRunner(envelope([]))
    result = await adapter(runner).execute(request("search_logs"))
    assert result.error is not None and result.error.code.value == "invalid_result"
    assert runner.calls == []


async def test_shouldListOnlyTheMonitorsThatAreInAlertOrWarn() -> None:
    monitors = [
        {
            "id": 1,
            "name": "High error rate",
            "overall_state": "Alert",
            "query": "avg(last_5m):x > 1",
            "type": "query alert",
        },
        {"id": 2, "name": "Disk almost full", "overall_state": "Warn", "query": "y", "type": "metric alert"},
        {"id": 3, "name": "Quiet one", "overall_state": "OK", "query": "z", "type": "metric alert"},
        {"id": 4, "name": "Idle one", "overall_state": "No Data", "query": "w", "type": "metric alert"},
    ]
    runner = ScriptedRunner(envelope(monitors, count=4, truncated=False))
    result = await adapter(runner).execute(request("list_problems"))
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("monitors") : argv.index("monitors") + 2] == ["monitors", "list"]
    rows = result.rows or []
    assert [r["event.name"] for r in rows] == ["High error rate", "Disk almost full"]
    assert rows[0]["state"] == "Alert"
    assert rows[0]["id"] == 1


async def test_shouldRunAMetricQueryAndReturnTheNumbersAsOneSeries() -> None:
    data = {
        "series": [
            {
                "metric": "system.cpu.user",
                "scope": "host:a",
                "pointlist": [[1000, 1.5], [2000, 2.5], [3000, None], [4000, 4.0]],
            }
        ]
    }
    runner = ScriptedRunner(envelope(data))
    result = await adapter(runner).execute(
        request("run_panel_query", query="avg:cpu{service:$service}", variables={"service": "order-gateway"})
    )
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("metrics") : argv.index("metrics") + 2] == ["metrics", "query"]
    assert "--query=avg:cpu{service:order-gateway}" in argv
    assert "--from=2026-12-03T09:00:00Z" in argv
    rows = result.rows or []
    assert rows[0]["values"] == [1.5, 2.5, 4.0]
    assert rows[0]["metric"] == "system.cpu.user"


async def test_shouldNotLetAServiceNameBreakOutOfAMetricQuery() -> None:
    runner = ScriptedRunner(envelope({"series": []}))
    result = await adapter(runner).execute(
        request("run_panel_query", query="avg:cpu{service:$service}", variables={"service": "a} or {b"})
    )
    assert result.error is not None
    assert runner.calls == []


DASHBOARD = {
    "id": "abc-def-ghi",
    "title": "Orders",
    "widgets": [
        {
            "definition": {
                "type": "query_value",
                "title": "Error rate",
                "requests": [
                    {
                        "queries": [
                            {"data_source": "metrics", "name": "q1", "query": "avg:errors{service:$service}"}
                        ],
                        "conditional_formats": [
                            {"comparator": ">", "value": 5, "palette": "white_on_red"},
                            {"comparator": "<=", "value": 5, "palette": "white_on_green"},
                        ],
                    }
                ],
            }
        },
        {
            "definition": {
                "type": "group",
                "title": "Latency",
                "widgets": [
                    {
                        "definition": {
                            "type": "timeseries",
                            "title": "p95",
                            "requests": [{"q": "avg:latency.p95{service:$service}"}],
                            "markers": [{"value": "y > 800", "display_type": "error dashed"}],
                        }
                    },
                    {"definition": {"type": "note", "content": "text only"}},
                    {
                        "definition": {
                            "type": "timeseries",
                            "title": "Logs",
                            "requests": [{"queries": [{"data_source": "logs", "query": "service:x"}]}],
                        }
                    },
                ],
            }
        },
    ],
}


async def test_shouldReadADashboardAsPanelsWithTheirOwnThresholds() -> None:
    runner = ScriptedRunner(envelope(DASHBOARD))
    result = await adapter(runner).execute(request("get_dashboard", dashboardRef="abc-def-ghi"))
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("dashboards") : argv.index("dashboards") + 3] == [
        "dashboards",
        "get",
        "abc-def-ghi",
    ]
    rows = result.rows or []
    assert [(r["panel"], r["query"], r.get("threshold")) for r in rows] == [
        ("Error rate", "avg:errors{service:$service}", 5.0),
        ("p95", "avg:latency.p95{service:$service}", 800.0),
    ]


async def test_shouldRefuseABadDashboardReference() -> None:
    runner = ScriptedRunner(envelope({}))
    result = await adapter(runner).execute(request("get_dashboard", dashboardRef="a b; rm -rf"))
    assert result.error is not None and result.error.code.value == "invalid_result"
    assert runner.calls == []


def test_shouldFindADatadogDashboardIdInItsUrl() -> None:
    assert dashboard_ref(None, "https://app.datadoghq.com/dashboard/abc-def-ghi/orders?x=1") == "abc-def-ghi"
    assert dashboard_ref("zzz-yyy-xxx", "https://app.datadoghq.com/dashboard/abc-def-ghi") == "zzz-yyy-xxx"


def test_shouldNotOfferServiceHealthYet() -> None:
    assert "service_health" not in DatadogAdapter.supports
    assert DatadogAdapter.supports == {
        "search_logs",
        "get_trace",
        "list_problems",
        "get_dashboard",
        "run_panel_query",
    }


def test_shouldAllowOnlyTheFiveReadCommands() -> None:
    for command in ("logs search", "traces search", "monitors list", "metrics query", "dashboards get"):
        ALLOWED_COMMANDS.check(command)
    for command in ("monitors delete", "dashboards create", "logs aggregate", "auth login", "monitors mute"):
        with pytest.raises(PermissionError):
            ALLOWED_COMMANDS.check(command)


@pytest.mark.parametrize(
    ("stderr", "code", "retryable"),
    [
        (
            "Error: ResponseError status: 403 Forbidden Failed permission authorization checks",
            "unauthorized",
            False,
        ),
        ("Error: 401 Unauthorized invalid API key", "unauthorized", False),
        ("Error: status: 429 Too Many Requests", "rate_limited", True),
        ("Error: status: 503 Service Unavailable", "unavailable", True),
        ("Error: something odd happened", "other", False),
    ],
)
async def test_shouldNameWhyAReadFailed(stderr: str, code: str, retryable: bool) -> None:
    runner = ScriptedRunner(CliResult(1, "", stderr))
    result = await adapter(runner).execute(request("search_logs", query="*"))
    assert result.error is not None
    assert result.error.code.value == code
    assert result.error.retryable is retryable
    assert "api-secret-value" not in result.error.message


async def test_shouldReportATimeout() -> None:
    runner = ScriptedRunner(CliResult(-1, "", "", timed_out=True))
    result = await adapter(runner).execute(request("search_logs", query="*"))
    assert result.error is not None and result.error.code.value == "timeout" and result.error.retryable


async def test_shouldRejectAnAnswerThatIsNotTheExpectedJson() -> None:
    result = await adapter(ScriptedRunner(CliResult(0, "not json", ""))).execute(
        request("search_logs", query="*")
    )
    assert result.error is not None and result.error.code.value == "invalid_result"


async def test_shouldIgnoreTheFlexFallbackWarningOnStderr() -> None:
    runner = ScriptedRunner(
        CliResult(
            0,
            json.dumps({"status": "success", "data": [log("ok")], "metadata": {"count": 1}}),
            "Flex log storage is unavailable",
        )
    )
    result = await adapter(runner).execute(request("search_logs", query="*"))
    assert result.error is None and len(result.rows or []) == 1


async def test_shouldRefuseToReadWithoutASecretReference() -> None:
    bare = DatadogAdapter(
        Datadog(app_key_ref="env:TEST_DD_APP"), runner=ScriptedRunner(envelope([])), resolver=resolver
    )
    result = await bare.execute(request("search_logs", query="*"))
    assert result.error is not None and result.error.code.value == "unauthorized"


async def test_shouldSayWhenTheAppKeyIsMissing() -> None:
    runner = ScriptedRunner(envelope([]))
    missing = DatadogAdapter(
        Datadog(app_key_ref="env:NOT_THERE"), runner=runner, resolver=resolver
    ).for_connector(CONNECTOR)
    result = await missing.execute(request("search_logs", query="*"))
    assert result.error is not None and result.error.code.value == "unauthorized"
    assert "app key" in result.error.message.lower()
    assert runner.calls == []


def test_shouldRegisterTheDatadogAdapterWhenEnabled() -> None:
    registry = build_registry(Settings())
    assert isinstance(registry.get("Anything", "datadog"), DatadogAdapter)
    off = Settings(agent=AgentConfig(datadog=Datadog(enabled=False)))
    assert build_registry(off).get("Anything", "datadog") is None


async def test_shouldBeChosenByTheHubFromTheToolsVendor() -> None:
    runner = ScriptedRunner(envelope([log("ok")], count=1))
    registry = AdapterRegistry()
    registry.register(
        DatadogAdapter(Datadog(app_key_ref="env:TEST_DD_APP"), runner=runner, resolver=resolver)
    )
    hub = AdapterHub(
        run_id="11111111-1111-4111-8111-111111111111",
        registry=registry,
        connectors=[CONNECTOR.model_copy(update={"tool": "Datadog Logs"})],
        config=AgentConfig(),
        logger=RunLogger("run-1", "off"),
        reads_limit=10,
    )
    result = await hub.call(request("search_logs", query="*").model_copy(update={"tool": "Datadog Logs"}))
    assert result.error is None
    assert runner.calls[0]["env"]["DD_API_KEY"] == "api-secret-value"


TRACE = "19e5ec4ae94a069a6140bd23427ee394"


def span(service: str, operation: str, resource: str, start: str, **custom: Any) -> dict[str, Any]:
    return {
        "type": "spans",
        "attributes": {
            "service": service,
            "operation_name": operation,
            "resource_name": resource,
            "span_id": "1",
            "parent_id": "0",
            "start_timestamp": start,
            "error": custom.pop("error", None),
            "custom": {
                "duration": 1_000_000,
                "otel": {"trace_id": TRACE, **custom.pop("otel", {})},
                **custom,
            },
        },
    }


async def test_shouldReadATraceBySpanSearchOnItsIdAndReshapeTheSpans() -> None:
    spans = [
        span(
            "order-gateway",
            "http.server.request",
            "POST /api/orders",
            "2026-12-03T09:30:00Z",
            http={"status_code": "201"},
        ),
        span(
            "product-api",
            "http.server.request",
            "POST /api/products/{id}/reserve",
            "2026-12-03T09:30:01Z",
            http={"status_code": 503},
        ),
        span(
            "fulfillment-worker",
            "kafka.process",
            "process order.created",
            "2026-12-03T09:30:02Z",
            otel={"status_code": "Error"},
        ),
        span(
            "notification-service",
            "aws.s3.request",
            "PutObject S3",
            "2026-12-03T09:30:03Z",
            error={"message": "x"},
        ),
    ]
    runner = ScriptedRunner(envelope(spans, count=4))
    result = await adapter(runner).execute(request("get_trace", traceId=TRACE.upper()))
    argv = runner.calls[0]["argv"]
    assert argv[argv.index("traces") : argv.index("traces") + 2] == ["traces", "search"]
    assert f"--query=trace_id:{TRACE}" in argv
    assert "--sort=timestamp" in argv
    rows = result.rows or []
    assert [r["service.name"] for r in rows] == [
        "order-gateway",
        "product-api",
        "fulfillment-worker",
        "notification-service",
    ]
    assert [r["request.is_failed"] for r in rows] == [False, True, True, True]
    assert rows[0]["span.name"] == "POST /api/orders"
    assert rows[0]["start_time"] == "2026-12-03T09:30:00Z"
    assert rows[0]["duration"] == 1_000_000
    assert rows[1]["http.status_code"] == 503


async def test_shouldReadAWholeTraceNotJustThePageSize() -> None:
    many = [span("a", "x", f"r{i}", "2026-12-03T09:30:00Z") for i in range(120)]
    result = await adapter(ScriptedRunner(envelope(many, count=120)), max_rows=50).execute(
        request("get_trace", traceId=TRACE)
    )
    assert len(result.rows or []) == 120


async def test_shouldRefuseATraceIdThatIsNotThirtyTwoHexDigits() -> None:
    runner = ScriptedRunner(envelope([]))
    for bad in ("ORD-1", "abc", TRACE + "0", 'x" or 1=1'):
        result = await adapter(runner).execute(request("get_trace", traceId=bad))
        assert result.error is not None and result.error.code.value == "invalid_result"
    assert runner.calls == []


async def test_shouldNameAnHttpClientSpanByMethodAndPath() -> None:
    client = span(
        "order-gateway",
        "http.client.request",
        "POST",
        "2026-12-03T09:30:00Z",
        http={"url_details": {"path": "/api/products/3/reserve"}},
    )
    result = await adapter(ScriptedRunner(envelope([client]))).execute(request("get_trace", traceId=TRACE))
    assert (result.rows or [])[0]["span.name"] == "POST /api/products/3/reserve"


def test_shouldNotCarryAnExperimentalNote() -> None:
    assert DatadogAdapter.experimental is None
