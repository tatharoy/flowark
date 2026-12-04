"""The flow line: with an identifier, a trace id in the log lines and a tool that reads traces, the answer says in one line how the
request moved through the systems and where a span failed. It works for any vendor that supports `get_trace` (Dynatrace, Datadog,
a future CLI): the code only sees spans with `service.name`, `start_time`, `span.name` and `request.is_failed`."""

from __future__ import annotations

from typing import Any

from flowark_agent.reduce_signals import reduce_spans
from flowark_agent.rules import flow_line
from tests.test_follow import lines
from tests.test_m2e import SUCCESS_ANSWER, model_script, run, tools_with_infrastructure

TRACE = "19e5ec4ae94a069a6140bd23427ee394"
STEPS = [(1, "logs"), (2, "logs"), (3, "logs")]
NAMES = ["Order API", "Payment API", "Fraud Check Lambda"]


def span(service: str, name: str, second: int, failed: bool = False) -> dict[str, Any]:
    return {
        "service.name": service,
        "span.name": name,
        "start_time": f"2026-11-05T09:14:0{second}Z",
        "duration": 1_000_000,
        "request.is_failed": failed,
    }


def spans(failed_in: str | None = None) -> list[dict[str, Any]]:
    return [
        span("order-api", "POST /orders", 0),
        span("payment-api", "POST /charge", 1, failed_in == "payment-api"),
        span("fraud-check-lambda", "score", 2, failed_in == "fraud-check-lambda"),
        span("payment-api", "db.query", 3),
    ]


def recordings(tools: dict[str, Any], trace: Any) -> list[dict[str, Any]]:
    q = {e["systemId"]: e["queries"][0] for e in tools["get_queries"]["systems"]}
    rows = [{"message": "step done, HTTP 201", "trace_id": TRACE}]
    return [lines(q[i], rows) for i in (1, 2, 3)] + [
        {"tool": "Splunk", "operation": "get_trace", "result": trace}
    ]


CAPS = {"Splunk": ["search_logs", "get_trace"]}


async def ask(trace: Any, caps: dict[str, list[str]] | None = CAPS) -> Any:
    tools = tools_with_infrastructure()
    model = model_script(answer=SUCCESS_ANSWER, steps=STEPS)
    out, adapters, _ = await run(
        "what happened to order ORD-F58611", model, tools, recordings(tools, trace), caps
    )
    return out, adapters


async def test_the_answer_says_how_the_request_moved_and_where_a_span_failed() -> None:
    out, adapters = await ask(spans("payment-api"))
    assert (
        out.answer["flow"]
        == "Trace: Order API → Payment API → Fraud Check Lambda. Span failed in Payment API: POST /charge."
    )
    reads = [r.operation.value for a in adapters for r in a.requests]
    assert reads.count("get_trace") == 1  # one trace read, whatever the number of systems
    assert [r.traceId for a in adapters for r in a.requests if r.operation.value == "get_trace"] == [TRACE]


async def test_a_trace_without_a_failed_span_says_so() -> None:
    out, _ = await ask(spans())
    assert out.answer["flow"] == "Trace: Order API → Payment API → Fraud Check Lambda. No span failed."


async def test_no_flow_line_without_a_tool_that_reads_traces() -> None:
    out, adapters = await ask(spans(), {"Splunk": ["search_logs"]})
    assert "flow" not in out.answer
    assert "get_trace" not in [r.operation.value for a in adapters for r in a.requests]


async def test_no_flow_line_when_the_trace_has_no_spans_and_the_answer_is_unchanged() -> None:
    out, _ = await ask([])
    assert "flow" not in out.answer
    assert out.answer["verdict"] == "success"


async def test_flow_line_names_the_services_as_systems_and_makes_unknown_ones_readable() -> None:
    summary = reduce_spans([span("order-api", "a", 0), span("mystery-svc", "b", 1)])
    assert flow_line(summary, NAMES, []) == "Trace: Order API → Mystery Svc. No span failed."


async def test_flow_line_points_to_the_logs_when_only_the_logs_show_the_failure() -> None:
    summary = reduce_spans(spans())
    assert flow_line(summary, NAMES, ["Fraud Check Lambda"]).endswith(
        "No span failed. The error is in the logs of Fraud Check Lambda."
    )


async def test_flow_line_is_short_and_absent_without_spans() -> None:
    assert flow_line(reduce_spans([]), NAMES, []) is None
    many = reduce_spans([span(f"service-{i}", "x", 0) for i in range(60)])
    assert len(flow_line(many, [], []) or "") <= 400
