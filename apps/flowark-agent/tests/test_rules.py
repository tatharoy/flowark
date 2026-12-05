"""The rules that judge a system in code (no model): what counts as a failure, one-line rows, counts, external calls."""

from __future__ import annotations

from flowark_agent.config import AgentConfig
from flowark_agent.reduce_signals import reduce_spans
from flowark_agent.rules import (
    clean_line,
    count_line,
    external_calls,
    judge_health,
    judge_logs,
    judge_trace,
)

GATEWAY = "Order Gateway"


def row(content: str, level: str | None = None, **extra: object) -> dict[str, object]:
    out: dict[str, object] = {"timestamp": "2026-12-02T05:22:34.898000000Z", "content": content, **extra}
    if level:
        out["loglevel"] = level
    return out


# --- config ------------------------------------------------------------------------------------------------------


def test_subagents_judge_in_code_by_default_and_the_model_judge_is_opt_in() -> None:
    assert AgentConfig().subagents.judge == "rules"
    assert AgentConfig.model_validate({"subagents": {"judge": "model"}}).subagents.judge == "model"


# --- cleaning a line ---------------------------------------------------------------------------------------------


def test_a_line_loses_its_timestamps_pid_level_and_tool_noise_and_is_cut_to_the_limit() -> None:
    assert (
        clean_line(
            "2026-12-02T05:22:34.845000000Z Cannot fulfil order ORD-87FB36: quantity 25 exceeds warehouse limit 20"
        )
        == "Cannot fulfil order ORD-87FB36: quantity 25 exceeds warehouse limit 20"
    )
    assert (
        clean_line("2026-12-02T05:22:34Z 2026-12-02 05:22:34.825 UTC [687] DETAIL:  parameters: $1 = 'ORD-1'")
        == "parameters: $1 = 'ORD-1'"
    )
    assert (
        clean_line("14:02:39.118 payment-api ERROR corr=PAY-1 HikariPool-1 - Connection is not available")
        == "HikariPool-1 - Connection is not available"
    )
    long = clean_line("x" * 300, limit=120)
    assert len(long) == 120 and long.endswith("…")


# --- the log agent -----------------------------------------------------------------------------------------------


def test_no_rows_is_unknown_with_the_plain_summary() -> None:
    v = judge_logs(GATEWAY, [], 0, [], [])
    assert (v.status, v.confidence, v.summary) == ("unknown", "unknown", "No log lines found.")
    assert v.evidence == ["0 log lines, 0 errors"]


def test_an_error_level_line_is_a_confirmed_failure_with_a_one_line_reason() -> None:
    rows = [
        row("Placing order ORD-9730CF: 500 x product 3", "INFO"),
        row("Order ORD-9730CF rejected, stock reservation answered 409", "ERROR"),
    ]
    v = judge_logs(GATEWAY, rows, 2, [], [])
    assert (v.status, v.confidence) == ("failed", "confirmed")
    assert v.reason == "Order ORD-9730CF rejected, stock reservation answered 409"
    assert v.summary == "Order Gateway: Order ORD-9730CF rejected, stock reservation answered 409"
    assert len(v.summary) <= 110
    assert v.evidence[0] == "2 log lines, 1 error"
    assert v.evidence[1] == "Order ORD-9730CF rejected, stock reservation answered 409"  # failing lines first


def test_the_500_in_a_quantity_is_not_a_status_code_but_a_status_phrase_is() -> None:
    ok = judge_logs(GATEWAY, [row("Placing order ORD-1: 500 x product 3", "INFO")], 1, [], [])
    assert ok.status == "ok" and ok.confidence == "inferred"
    assert (
        judge_logs(GATEWAY, [row("POST /api/orders returned 503 to the client")], 1, [], []).status
        == "failed"
    )
    assert (
        judge_logs(GATEWAY, [row("done", None, **{"http.status_code": "404"})], 1, [], []).status == "failed"
    )
    assert judge_logs(GATEWAY, [row("done", None, **{"http.status_code": 201})], 1, [], []).status == "ok"


def test_the_task_failure_indicators_count_and_so_do_error_words_but_not_no_errors() -> None:
    assert judge_logs(GATEWAY, [row("payment declined by bank")], 1, ["declined"], []).status == "failed"
    assert judge_logs(GATEWAY, [row("Cannot fulfil order ORD-1")], 1, [], []).status == "failed"
    assert judge_logs(GATEWAY, [row("batch finished with no errors")], 1, [], []).status == "ok"
    # an explicit INFO level is not turned into a failure by a word alone
    assert judge_logs(GATEWAY, [row("retry after timeout recovered", "INFO")], 1, [], []).status == "ok"
    # a warning is a failure only when it says what went wrong
    assert judge_logs(GATEWAY, [row("slow response", "WARN")], 1, [], []).status == "ok"
    assert judge_logs(GATEWAY, [row("upstream timeout", "WARN")], 1, [], []).status == "failed"


def test_a_success_indicator_without_a_failure_is_confirmed_ok_otherwise_ok_is_inferred() -> None:
    confirmed = judge_logs(GATEWAY, [row("payment created")], 1, [], ["payment created"])
    assert (confirmed.status, confirmed.confidence) == ("ok", "confirmed")
    assert confirmed.summary == "Order Gateway: payment created"
    inferred = judge_logs(GATEWAY, [row("a"), row("b"), row("c")], 3, [], [])
    assert (inferred.status, inferred.confidence) == ("ok", "inferred")
    assert inferred.summary == "Order Gateway: 3 log lines, no errors."
    assert inferred.evidence[0] == "3 log lines, 0 errors"


def test_the_summary_is_one_line_of_at_most_110_characters_and_evidence_at_most_four_lines() -> None:
    rows = [row("Order failed: " + "very long detail " * 30, "ERROR") for _ in range(6)]
    v = judge_logs("Fulfillment Worker", rows, 120, [], [])
    assert len(v.summary) <= 110 and "\n" not in v.summary
    assert len(v.evidence) == 4 and v.evidence[0] == "120 log lines, 6 errors"
    assert all(len(line) <= 121 for line in v.evidence[1:])


def test_the_count_line_says_one_for_one() -> None:
    assert count_line(1, 1) == "1 log line, 1 error"
    assert count_line(3, 0) == "3 log lines, 0 errors"


# --- the trace agent ---------------------------------------------------------------------------------------------

SPANS = [
    {
        "start_time": "2026-11-05T09:14:00Z",
        "span.name": "POST /orders",
        "service.name": "order-api",
        "duration": "9",
    },
    {
        "start_time": "2026-11-05T09:14:01Z",
        "span.name": "POST /payments",
        "service.name": "payment-api",
        "request.is_failed": True,
    },
]


def test_a_failed_span_in_this_system_is_a_confirmed_failure() -> None:
    v = judge_trace("Payment API", reduce_spans(SPANS, "payment-api"))
    assert (v.status, v.confidence) == ("failed", "confirmed")
    assert v.summary == "Span POST /payments failed in payment-api"
    assert v.evidence[0] == "2 spans, 1 failed"


def test_a_failed_span_only_elsewhere_in_the_trace_means_affected_not_failed() -> None:
    v = judge_trace("Order API", reduce_spans(SPANS, "order-api"))
    assert (v.status, v.confidence) == ("affected", "confirmed")
    assert v.summary == "Span POST /payments failed in payment-api"


def test_spans_without_failures_are_ok_and_no_spans_is_unknown() -> None:
    ok = judge_trace("Order API", reduce_spans(SPANS[:1], "order-api"))
    assert (ok.status, ok.confidence, ok.summary) == ("ok", "confirmed", "1 spans, none failed")
    none = judge_trace("Order API", reduce_spans([], "order-api"))
    assert (none.status, none.confidence, none.summary) == (
        "unknown",
        "unknown",
        "No spans found for this trace.",
    )
    assert none.evidence == ["0 spans, 0 failed"]


# --- the health agent --------------------------------------------------------------------------------------------


def test_a_red_panel_means_affected_with_its_verdict_source_as_confidence() -> None:
    facts = [
        {
            "dashboard": "Kafka",
            "panel": "lag",
            "value": 48200.0,
            "trend": "rising",
            "verdict": "red",
            "verdictSource": "panel_threshold",
            "confidence": "confirmed",
            "threshold": 10000.0,
            "baseline": None,
        },
        {
            "dashboard": "Kafka",
            "panel": "rate",
            "value": 3.0,
            "trend": "flat",
            "verdict": "ok",
            "verdictSource": "panel_threshold",
            "confidence": "confirmed",
            "threshold": 10.0,
            "baseline": None,
        },
    ]
    v = judge_health("Kafka", "kafka", 0, 0, [], facts)
    assert (v.status, v.confidence) == ("affected", "confirmed")
    assert v.summary == "Kafka: lag is 48200 (threshold 10000), rising"
    assert v.evidence[0] == "2 panels, 0 open problems"
    baseline = [
        {
            **facts[0],
            "verdictSource": "baseline",
            "confidence": "inferred",
            "threshold": None,
            "baseline": 1100.0,
        }
    ]
    assert judge_health("Kafka", "kafka", 0, 0, [], baseline).confidence == "inferred"


facts_red = {
    "dashboard": "Kafka",
    "panel": "lag",
    "value": 48200.0,
    "trend": "rising",
    "verdict": "red",
    "verdictSource": "problem",
    "confidence": "confirmed",
    "threshold": None,
    "baseline": None,
}


def test_an_open_problem_on_the_service_means_affected_and_no_verdict_means_unknown() -> None:
    problem = judge_health("Payment API", "payment-svc", 2, 5, [], [])
    assert (problem.status, problem.confidence) == ("affected", "confirmed")
    assert problem.summary == "Payment API: 2 open problems on payment-svc"
    quiet = judge_health("Payment API", "payment-svc", 0, 0, [{"requests": 1000, "failed": 212}], [])
    assert quiet.status == "unknown" and "no threshold" in quiet.summary.lower()
    assert any("212" in line for line in quiet.evidence)  # failure counts are shown as numbers, not judged
    # the tool was asked for problems and has none: ok, inferred (no problem is not proof); a red panel still wins
    clear = judge_health("Payment API", "payment-svc", 0, 3, [], [], problems_read=True)
    assert (clear.status, clear.confidence) == ("ok", "inferred")
    assert clear.summary == "Payment API: no open problems on payment-svc."
    both = judge_health("Kafka", "kafka", 1, 1, [], [facts_red], problems_read=True)
    assert both.summary.startswith("Kafka: lag is 48200")  # the panel's numbers, not just "a problem is open"
    fine = judge_health(
        "Payment API",
        "payment-svc",
        0,
        0,
        [],
        [
            {
                "dashboard": "D",
                "panel": "p",
                "value": 1.0,
                "trend": "flat",
                "verdict": "ok",
                "verdictSource": "panel_threshold",
                "confidence": "confirmed",
                "threshold": 5.0,
                "baseline": None,
            }
        ],
    )
    assert (fine.status, fine.confidence) == ("ok", "confirmed")


# --- external systems called from a system's logs ----------------------------------------------------------------


def test_a_log_line_that_names_an_external_system_gives_how_the_call_looked_from_here() -> None:
    rows = [
        row("calling customer-api for ORD-1", "INFO"),
        row("Customer API answered 503 after 30000 ms", "ERROR"),
        row("done"),
    ]
    calls = external_calls(rows, [{"id": 6, "name": "Customer API"}], [])
    assert len(calls) == 1
    assert calls[0]["systemId"] == 6 and calls[0]["status"] == "failed"
    assert calls[0]["reason"] == "Customer API answered 503 after 30000 ms"
    ok = external_calls([row("Customer API call ok", "INFO")], [{"id": 6, "name": "Customer API"}], [])
    assert ok[0]["status"] == "ok"
    assert external_calls([row("nothing relevant")], [{"id": 6, "name": "Customer API"}], []) == []


def test_the_level_word_in_the_text_counts_even_though_the_cleaned_line_does_not_show_it() -> None:
    v = judge_logs(GATEWAY, [{"_time": "t", "message": "ERROR customer-api 503 after 30000 ms"}], 1, [], [])
    assert v.status == "failed" and v.reason == "customer-api 503 after 30000 ms"


def test_the_judge_can_be_switched_by_environment_variable(monkeypatch) -> None:  # type: ignore[no-untyped-def]
    from flowark_agent.config import load_settings  # noqa: PLC0415

    monkeypatch.setenv("FLOWARK_AGENT__SUBAGENTS__JUDGE", "model")
    assert load_settings("does-not-exist.yml").agent.subagents.judge == "model"
