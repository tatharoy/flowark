"""Trace and health agents on Dynatrace-shaped data: what they read, how code reduces it, what the model is asked."""

from __future__ import annotations

import copy
import json
from typing import Any

from evals.runner import base_tools
from flowark_agent.adapters import FakeAdapter
from flowark_agent.config import AgentConfig, Subagents
from flowark_agent.harness import connectors, run_offline, run_request
from flowark_agent.llm import FakeModel
from flowark_agent.reduce_signals import (
    BASELINE_FACTOR,
    dashboard_ref,
    extract_trace_ids,
    judge_panel,
    looks_like_trace_id,
    numeric_series,
    reduce_spans,
    trend_of,
)

# What the model is asked and what is read are checked with the model judge (`agent.subagents.judge: model`, kept for
# experiments); the default rules judge has its own tests in test_rules.py and test_rules_runs.py.
MODEL_JUDGE = AgentConfig(subagents=Subagents(judge="model"))

TRACE = "4bf92f3577b34da6a3ce929d0e0e4736"
DASH_URL = (
    "https://abc12345.apps.dynatrace.com/ui/document/v0/#/dashboards/5f0c7d0e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
)
DASH_ID = "5f0c7d0e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
JUDGE_OK = {"status": "ok", "confidence": "confirmed", "summary": "fine", "evidence": []}
SPANS = [
    {
        "start_time": "2026-11-05T09:14:00Z",
        "span.name": "POST /orders",
        "service.name": "order-api",
        "duration": "900000000",
    },
    {
        "start_time": "2026-11-05T09:14:01Z",
        "span.name": "POST /payments",
        "service.name": "payment-api",
        "duration": "30000000000",
        "request.is_failed": True,
    },
    {
        "start_time": "2026-11-05T09:14:02Z",
        "span.name": "fraud-check",
        "service.name": "fraud-check",
        "duration": "250000000",
        "span.status_code": "error",
    },
]


def model(**script: Any) -> FakeModel:
    base: dict[str, Any] = {
        "focus": [{"identifier": "ord-1", "workflowId": 1}],
        "answer": [{"headline": "done"}],
    }
    base.update(script)
    return FakeModel(
        {k: [json.dumps(v) if not isinstance(v, str) else v for v in vals] for k, vals in base.items()}
    )


def dynatrace(script: dict[str, list[Any]]) -> FakeAdapter:
    adapter = FakeAdapter("Dynatrace", script)
    adapter.vendor = "dynatrace"
    return adapter


async def run(
    m: FakeModel,
    adapter: FakeAdapter,
    caps: list[str],
    *,
    limits: dict[str, Any] | None = None,
    tools: dict[str, Any] | None = None,
) -> Any:
    request = run_request("q", connectors=connectors(("Dynatrace", caps)), limits=limits)
    responses = copy.deepcopy(base_tools())
    for name, body in (tools or {}).items():
        responses[name] = body
    # the recorded queries of the demo product are Splunk and Datadog; here they run on Dynatrace
    responses = json.loads(
        json.dumps(responses).replace('"Splunk"', '"Dynatrace"').replace('"Datadog"', '"Dynatrace"')
    )
    return await run_offline(
        request=request, tool_responses=responses, model=m, adapters=[adapter], config=MODEL_JUDGE
    )


def reads(adapter: FakeAdapter) -> list[str]:
    return [r.operation.value for r in adapter.requests]


# --- reducers ----------------------------------------------------------------------------------------------------


def test_trace_ids_are_taken_from_the_usual_keys_only_and_most_frequent_first() -> None:
    other = "00000000000000000000000000000001"
    rows = [
        {"trace_id": TRACE},
        {"dt.trace_id": TRACE.upper()},
        {"trace.id": other},
        {"message": f"trace {TRACE}"},
        {"traceId": "short"},
    ]
    assert extract_trace_ids(rows) == [TRACE, other]
    assert (
        looks_like_trace_id(TRACE)
        and not looks_like_trace_id("ORD-2026-7f3a")
        and not looks_like_trace_id(None)
    )


def test_spans_are_reduced_to_services_slow_and_failed_spans_and_where_it_stopped() -> None:
    reduced = reduce_spans(SPANS, "payment-api")
    assert reduced.spans == 3 and reduced.failed == 2
    assert reduced.services["payment-api"] == {"spans": 1, "failed": 1}
    text = "\n".join(reduced.lines)
    assert "payment-api: 1 spans, 1 failed (this system)" in text
    assert "slow span: POST /payments in payment-api duration=30000000000" in text
    assert reduced.stopped_at == "fraud-check: fraud-check"
    assert reduce_spans([], None).stopped_at is None


def test_dashboard_refs_come_from_the_stored_ref_or_the_url() -> None:
    assert dashboard_ref("stored", DASH_URL) == "stored"
    assert dashboard_ref(None, DASH_URL) == DASH_ID
    assert dashboard_ref(None, "https://grafana.example.com/d/kafka-lag-uid/kafka") == "kafka-lag-uid"
    assert dashboard_ref(None, "https://example.com/nothing") is None and dashboard_ref(None, None) is None


def test_panel_numbers_come_from_a_timeseries_array_or_the_first_numeric_column() -> None:
    assert numeric_series([{"interval": 60, "lag": [1, 2, "3", None]}]) == [1.0, 2.0, 3.0]
    assert numeric_series([{"host": "a", "cpu": 40}, {"host": "b", "cpu": "55.5"}]) == [40.0, 55.5]
    assert numeric_series([{"host": "a"}]) == []
    assert (
        trend_of([1, 1, 1, 9, 9, 9]) == "rising"
        and trend_of([9, 9, 9, 1, 1, 1]) == "falling"
        and trend_of([5]) == "flat"
    )


def test_a_panels_verdict_follows_the_order_threshold_problem_baseline_none() -> None:
    by_threshold = judge_panel("D", "lag", [5, 20], threshold=10, problem_open=True, baseline=[1])
    assert (by_threshold.verdict, by_threshold.source, by_threshold.confidence) == (
        "red",
        "panel_threshold",
        "confirmed",
    )
    assert judge_panel("D", "lag", [5, 8], threshold=10, problem_open=False).verdict == "ok"
    by_problem = judge_panel("D", "lag", [5, 8], threshold=None, problem_open=True)
    assert (by_problem.verdict, by_problem.source, by_problem.confidence) == ("red", "problem", "confirmed")
    by_baseline = judge_panel("D", "lag", [5, 30], threshold=None, problem_open=False, baseline=[10])
    assert (by_baseline.verdict, by_baseline.source, by_baseline.confidence) == (
        "red",
        "baseline",
        "inferred",
    )
    assert (
        judge_panel(
            "D", "lag", [5, 10 * BASELINE_FACTOR - 1], threshold=None, problem_open=False, baseline=[10]
        ).verdict
        == "ok"
    )
    nothing = judge_panel("D", "lag", [5, 8], threshold=None, problem_open=False)
    assert (nothing.verdict, nothing.source, nothing.confidence, nothing.value, nothing.trend) == (
        "none",
        "none",
        "unknown",
        8,
        "rising",
    )


# --- the trace agent ---------------------------------------------------------------------------------------------


async def test_a_trace_id_as_the_identifier_goes_straight_to_get_trace() -> None:
    adapter = dynatrace({"get_trace": [SPANS]})
    m = model(
        focus=[{"identifier": TRACE, "workflowId": 1}],
        plan=[{"steps": [{"id": "t", "systemId": 2, "signal": "trace"}]}],
        trace=[
            {
                "status": "failed",
                "confidence": "confirmed",
                "summary": "payment span failed",
                "reason": "fraud check error",
            }
        ],
    )
    out = await run(m, adapter, ["get_trace"])
    assert reads(adapter) == ["get_trace"] and adapter.requests[0].traceId == TRACE
    prompt = next(c[3] for c in m.calls if c[1].startswith("trace:"))
    assert "3 spans, 2 failed" in prompt and "the request stopped at fraud-check" in prompt
    assert out.row("Payment API")["status"] == "failed" and out.hub.reads == 1


async def test_without_a_trace_id_the_trace_agent_reads_the_logs_once_and_takes_it_from_the_rows() -> None:
    adapter = dynatrace(
        {"search_logs": [[{"message": "payment started", "trace_id": TRACE}]], "get_trace": [SPANS]}
    )
    m = model(
        plan=[{"steps": [{"id": "t", "systemId": 2, "signal": "trace"}]}],
        trace=[{"status": "failed", "confidence": "confirmed", "summary": "failed in fraud-check"}],
    )
    out = await run(m, adapter, ["search_logs", "get_trace"])
    assert reads(adapter) == ["search_logs", "get_trace"] and adapter.requests[1].traceId == TRACE
    assert out.hub.reads == 2


async def test_a_trace_id_an_earlier_log_step_found_is_reused_without_another_log_read() -> None:
    adapter = dynatrace({"search_logs": [[{"message": "x", "dt.trace_id": TRACE}]], "get_trace": [SPANS]})
    plan = {
        "steps": [
            {"id": "l", "systemId": 2, "signal": "logs"},
            {"id": "t", "systemId": 2, "signal": "trace", "dependsOn": ["l"]},
        ]
    }
    m = model(plan=[plan], log=[JUDGE_OK], trace=[JUDGE_OK])
    await run(m, adapter, ["search_logs", "get_trace"])
    assert reads(adapter) == ["search_logs", "get_trace"]


async def test_no_trace_id_anywhere_gives_unknown_with_a_clear_note_and_no_invented_result() -> None:
    adapter = dynatrace({"search_logs": [[{"message": "payment started"}]], "get_trace": [SPANS]})
    m = model(plan=[{"steps": [{"id": "t", "systemId": 2, "signal": "trace"}]}])
    out = await run(m, adapter, ["search_logs", "get_trace"])
    row = out.row("Payment API")
    assert row["status"] == "unknown" and row["confidence"] == "unknown"
    assert "No trace id was found" in row["summary"] and row["linkIds"] == ["q-payment"]
    assert reads(adapter) == ["search_logs"] and not any(c[1].startswith("trace:") for c in m.calls)


async def test_a_trace_agent_without_a_get_trace_tool_is_not_checked() -> None:
    adapter = dynatrace({"search_logs": [[{"trace_id": TRACE}]]})
    m = model(plan=[{"steps": [{"id": "t", "systemId": 2, "signal": "trace"}]}])
    out = await run(m, adapter, ["search_logs"])
    assert out.row("Payment API")["status"] == "not_checked"


# --- the health agent --------------------------------------------------------------------------------------------

CONTEXT = {
    "by": "systemId",
    "responses": {
        "2": {
            "version": "flowark/v1",
            "runId": "x",
            "systemId": 2,
            "name": "Payment API",
            "type": "application",
            "fields": [{"name": "service", "value": "payment-svc", "tool": "Dynatrace"}],
            "dashboards": [{"name": "Payments overview", "tool": "Dynatrace", "url": DASH_URL}],
        }
    },
}
HEALTH_CAPS = ["list_problems", "service_health", "get_dashboard", "run_panel_query"]


def health_script(
    *,
    threshold: float | None,
    panel_values: list[float],
    problems: list[dict[str, Any]] | None = None,
    baseline: list[float] | None = None,
) -> dict[str, list[Any]]:
    panel: dict[str, Any] = {"panel": "Failure rate", "query": "timeseries failed=avg(x)"}
    if threshold is not None:
        panel["threshold"] = threshold
    return {
        "list_problems": [problems or []],
        "service_health": [[{"service.name": "payment-svc", "requests": 1000, "failed": 212}]],
        "get_dashboard": [[panel]],
        "run_panel_query": [[{"failed": panel_values}], [{"failed": baseline or [1.0]}]],
    }


async def health(adapter: FakeAdapter, **kwargs: Any) -> tuple[Any, FakeModel]:
    m = model(plan=[{"steps": [{"id": "h", "systemId": 2, "signal": "health"}]}], health=[JUDGE_OK])
    out = await run(m, adapter, HEALTH_CAPS, tools={"get_system_context": CONTEXT}, **kwargs)
    return out, m


def facts_of(m: FakeModel) -> list[dict[str, Any]]:
    prompt = next(c[3] for c in m.calls if c[1].startswith("health:"))
    block = prompt.split('<data source="dashboards">\n', 1)[1].split("\n</data>", 1)[0]
    return json.loads(block)  # type: ignore[no-any-return]


async def test_health_reads_the_systems_service_problems_and_dashboard_from_its_context() -> None:
    adapter = dynatrace(health_script(threshold=10, panel_values=[4, 8, 15]))
    out, m = await health(adapter)
    assert reads(adapter) == ["list_problems", "service_health", "get_dashboard", "run_panel_query"]
    assert adapter.requests[0].services == ["payment-svc"] and adapter.requests[1].services == ["payment-svc"]
    assert adapter.requests[2].dashboardRef == DASH_ID  # parsed from the dashboard's URL
    assert adapter.requests[3].variables == {"service": "payment-svc"}
    fact = facts_of(m)[0]
    assert (
        fact["verdict"],
        fact["verdictSource"],
        fact["confidence"],
        fact["threshold"],
        fact["value"],
        fact["trend"],
    ) == ("red", "panel_threshold", "confirmed", 10.0, 15.0, "rising")
    assert out.hub.reads == 4  # a panel with its own threshold needs no baseline read
    assert out.row("Payment API")["sources"][-1] == {
        "tool": "Dynatrace",
        "kind": "dashboard",
        "queryId": DASH_ID,
    }


async def test_an_open_problem_on_the_service_decides_the_verdict_before_any_baseline() -> None:
    problem = [
        {"event.name": "High failure rate on payment-svc", "event.status": "ACTIVE"},
        {"event.name": "Disk full on db-host"},
    ]
    adapter = dynatrace(health_script(threshold=None, panel_values=[1, 2, 3], problems=problem))
    out, m = await health(adapter)
    fact = facts_of(m)[0]
    assert (fact["verdict"], fact["verdictSource"], fact["confidence"]) == ("red", "problem", "confirmed")
    prompt = next(c[3] for c in m.calls if c[1].startswith("health:"))
    assert "1 open problems mention payment-svc (2 open in total)" in prompt and "Disk full" not in prompt
    assert out.hub.reads == 4


async def test_without_a_threshold_or_problem_the_same_window_a_day_earlier_gives_an_inferred_verdict() -> (
    None
):
    adapter = dynatrace(health_script(threshold=None, panel_values=[10, 20, 30], baseline=[10.0]))
    out, m = await health(adapter)
    fact = facts_of(m)[0]
    assert (fact["verdict"], fact["verdictSource"], fact["confidence"], fact["baseline"]) == (
        "red",
        "baseline",
        "inferred",
        10.0,
    )
    assert out.hub.reads == 5 and reads(adapter)[-2:] == ["run_panel_query", "run_panel_query"]
    earlier, now = adapter.requests[-1].window, adapter.requests[-2].window
    assert earlier.from_ < now.from_ and (now.from_ - earlier.from_).days == 1


async def test_a_panel_without_any_verdict_source_reports_value_and_trend_only() -> None:
    adapter = dynatrace(health_script(threshold=None, panel_values=[5, 5, 5], baseline=[0.0]))
    _, m = await health(adapter)
    fact = facts_of(m)[0]
    assert (fact["verdict"], fact["verdictSource"], fact["confidence"], fact["value"], fact["trend"]) == (
        "none",
        "none",
        "unknown",
        5.0,
        "flat",
    )


async def test_the_reads_budget_running_out_mid_way_gives_a_partial_finding_not_a_fake_complete_one() -> None:
    adapter = dynatrace(health_script(threshold=10, panel_values=[4, 8, 15]))
    out, m = await health(adapter, limits={"reads": 3})
    assert reads(adapter) == ["list_problems", "service_health", "get_dashboard"] and out.hub.reads == 3
    row = out.row("Payment API")
    assert row["checkError"]["code"] == "budget_reached" and row["status"] == "ok"
    prompt = next(c[3] for c in m.calls if c[1].startswith("health:"))
    assert "reads budget ran out" in prompt and "dashboards" not in prompt


async def test_a_second_health_step_after_the_budget_is_gone_is_not_checked() -> None:
    adapter = dynatrace(health_script(threshold=10, panel_values=[1]))
    plan = {
        "steps": [
            {"id": "h", "systemId": 2, "signal": "health"},
            {"id": "l", "systemId": 1, "signal": "logs", "dependsOn": ["h"]},
        ]
    }
    m = model(plan=[plan], health=[JUDGE_OK])
    out = await run(
        m, adapter, HEALTH_CAPS + ["search_logs"], limits={"reads": 4}, tools={"get_system_context": CONTEXT}
    )
    assert out.row("Order API")["status"] == "not_checked"
    assert out.row("Order API")["checkError"]["code"] == "budget_reached"


async def test_health_falls_back_to_the_system_name_and_the_task_dashboards_when_the_context_is_missing() -> (
    None
):
    adapter = dynatrace(health_script(threshold=10, panel_values=[1]))
    m = model(plan=[{"steps": [{"id": "h", "systemId": 2, "signal": "health"}]}], health=[JUDGE_OK])
    tools = copy.deepcopy(base_tools())
    tools["get_queries"]["dashboards"] = [{"name": "Overview", "tool": "Dynatrace", "ref": "dash-1"}]
    request = run_request("q", connectors=connectors(("Dynatrace", HEALTH_CAPS)))
    await run_offline(request=request, tool_responses=tools, model=m, adapters=[adapter], config=MODEL_JUDGE)
    assert adapter.requests[0].services == ["Payment API"]
    assert adapter.requests[2].dashboardRef == "dash-1"
