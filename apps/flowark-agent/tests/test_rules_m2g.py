"""M2g rules: the confirmed rule, grouped error lines, open problems, performance verdicts."""

from __future__ import annotations

from typing import Any

import pytest

from flowark_agent.rules import (
    PerfRead,
    has_success_status,
    judge_error_logs,
    judge_logs,
    judge_performance,
    judge_problems,
    normalise_message,
)


def row(message: str, **extra: Any) -> dict[str, Any]:
    return {"_time": "2026-11-05T09:14:00Z", "message": message, **extra}


# --- the confirmed rule -----------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    "message",
    [
        "POST /payments -> 201",
        "request done HTTP 200",
        "HTTP/1.1 200 OK",
        "status=201 order stored",
        '{"status":200,"order":"x"}',
        "Product API answered 200",
    ],
)
def test_should_confirm_an_ok_row_when_a_line_carries_a_defined_success_code(message: str) -> None:
    verdict = judge_logs("Order Gateway", [row(message)], 1, [], [], [200, 201])
    assert (verdict.status, verdict.confidence) == ("ok", "confirmed")
    assert verdict.summary == "Order Gateway: 1 log line, no errors."


def test_should_keep_an_ok_row_inferred_when_no_success_code_is_defined() -> None:
    verdict = judge_logs("Order Gateway", [row("POST /payments -> 201")], 1, [], [])
    assert (verdict.status, verdict.confidence) == ("ok", "inferred")
    assert judge_logs("Order Gateway", [row("-> 201")], 1, [], [], []).confidence == "inferred"


def test_should_not_confirm_with_a_code_the_connection_does_not_define() -> None:
    verdict = judge_logs("Order Gateway", [row("answered 202")], 1, [], [], [200, 201])
    assert verdict.confidence == "inferred"


def test_should_confirm_from_a_status_field_of_the_row() -> None:
    verdict = judge_logs(
        "Order Gateway", [row("order stored", **{"http.status_code": 201})], 1, [], [], [201]
    )
    assert verdict.confidence == "confirmed"


def test_should_still_confirm_with_a_success_indicator_and_keep_failures_first() -> None:
    assert judge_logs("A", [row("payment created")], 1, [], ["payment created"]).confidence == "confirmed"
    failed = judge_logs("A", [row("-> 201"), row("ERROR boom")], 2, [], [], [201])
    assert failed.status == "failed"


def test_has_success_status_is_false_without_codes() -> None:
    assert not has_success_status({}, "-> 201", [])


# --- error lines of a window -------------------------------------------------------------------------------------


def test_should_strip_digits_and_ids_when_grouping_error_messages() -> None:
    assert normalise_message("ERROR Order ORD-9730CF rejected, stock 0 with 1 requested") == (
        "Order # rejected, stock # with # requested"
    )
    assert normalise_message("2026-11-05T09:14:00Z ERROR quantity 25 exceeds warehouse limit 20") == (
        "quantity # exceeds warehouse limit #"
    )
    assert normalise_message("") == "(empty message)"


def test_should_report_the_count_and_the_most_frequent_message() -> None:
    rows = [
        row("ERROR quantity 25 exceeds warehouse limit 20"),
        row("ERROR quantity 30 exceeds warehouse limit 20"),
        row("ERROR quantity 41 exceeds warehouse limit 20"),
        row("ERROR database timeout after 3000 ms"),
        row("ERROR payment failed for ORD-1"),
    ]
    verdict = judge_error_logs("Fulfillment Worker", rows, 120)
    assert (verdict.status, verdict.confidence) == ("failed", "confirmed")
    assert verdict.summary == "120 error lines; most frequent: quantity # exceeds warehouse limit # (3)"
    assert verdict.evidence[0] == "120 error lines"
    assert verdict.evidence[1] == "3 x quantity # exceeds warehouse limit #"
    assert len(verdict.evidence) == 4


def test_should_use_the_row_count_when_the_total_is_smaller() -> None:
    verdict = judge_error_logs("A", [row("ERROR x 1")], 0)
    assert verdict.summary.startswith("1 error line;")


def test_should_say_ok_inferred_when_no_error_line_was_found() -> None:
    verdict = judge_error_logs("Order Gateway", [], 0)
    assert (verdict.status, verdict.confidence, verdict.summary) == (
        "ok",
        "inferred",
        "No error lines in the window.",
    )


def test_should_keep_the_error_row_one_short_line() -> None:
    verdict = judge_error_logs("A", [row("ERROR " + "very long message " * 20)], 1)
    assert len(verdict.summary) <= 110


# --- open problems -----------------------------------------------------------------------------------------------


def test_should_list_the_open_problem_count_and_the_first_title() -> None:
    rows = [{"event.name": "Response time degradation", "display_id": "P-1"}, {"event.name": "Failure rate"}]
    verdict = judge_problems(rows)
    assert (verdict.status, verdict.confidence) == ("affected", "confirmed")
    assert verdict.summary == "2 open problems, first: Response time degradation"
    assert verdict.evidence[0] == "2 open problems"


def test_should_say_no_open_problems_inferred() -> None:
    verdict = judge_problems([])
    assert (verdict.status, verdict.confidence, verdict.summary) == ("ok", "inferred", "No open problems.")


def test_should_fall_back_to_the_row_text_for_a_problem_without_a_title_field() -> None:
    assert judge_problems([{"x": "disk almost full"}]).summary.startswith("1 open problem, first:")


# --- performance -------------------------------------------------------------------------------------------------


def test_should_say_ok_with_p95_and_the_request_count() -> None:
    verdict = judge_performance("Product API", PerfRead(1950, 0, 80.0, 210.0, 200.0))
    assert (verdict.status, verdict.confidence) == ("ok", "inferred")
    assert verdict.summary == "Product API: p95 210 ms of 1,950 requests (health checks excluded)"
    assert verdict.evidence == ["1950 requests, 0 failed", "p50 80 ms, p95 210 ms", "yesterday p95 200 ms"]


def test_should_flag_p95_at_least_twice_the_baseline_and_100_ms_worse() -> None:
    verdict = judge_performance("Product API", PerfRead(1000, 0, 90.0, 840.0, 210.0))
    assert (verdict.status, verdict.confidence) == ("affected", "inferred")
    assert (
        verdict.summary
        == "Product API: p95 840 ms (yesterday 210 ms) of 1,000 requests (health checks excluded)"
    )


def test_should_not_flag_twice_the_baseline_when_the_difference_is_small() -> None:
    verdict = judge_performance("A", PerfRead(100, 0, 20.0, 80.0, 30.0))  # 2.6x but 50 ms
    assert verdict.status == "ok"


def test_should_not_flag_a_big_difference_below_twice_the_baseline() -> None:
    verdict = judge_performance("A", PerfRead(100, 0, 20.0, 1500.0, 1000.0))  # 500 ms but 1.5x
    assert verdict.status == "ok"


def test_should_flag_failures_as_affected_confirmed() -> None:
    verdict = judge_performance("A", PerfRead(1950, 12, 80.0, 210.0, 200.0))
    assert (verdict.status, verdict.confidence) == ("affected", "confirmed")
    assert verdict.summary == "A: 12 failed of 1,950 requests, p95 210 ms (health checks excluded)"


def test_should_word_the_baseline_as_last_week_when_the_question_compared_with_last_week() -> None:
    verdict = judge_performance("A", PerfRead(100, 0, 20.0, 900.0, 300.0, "last week"))
    assert verdict.summary.startswith("A: p95 900 ms (last week 300 ms) of 100 requests")
    assert verdict.evidence[-1] == "last week p95 300 ms"


def test_should_not_judge_p95_from_fewer_than_five_real_requests() -> None:
    verdict = judge_performance("Product API", PerfRead(4, 0, 5.0, 7911.0, 100.0))
    assert (verdict.status, verdict.confidence) == ("ok", "inferred")
    assert verdict.summary == "Product API: Only 4 requests in the window; p95 not judged"


def test_should_still_report_failures_among_few_requests() -> None:
    assert judge_performance("A", PerfRead(3, 1, 5.0, 9.0)).status == "affected"


def test_should_say_ok_without_a_baseline() -> None:
    verdict = judge_performance("A", PerfRead(10, 0, 5.0, 9.0))
    assert verdict.status == "ok"
    assert len(verdict.evidence) == 2


def test_should_say_unknown_without_requests() -> None:
    assert judge_performance("A", None).status == "unknown"
    assert judge_performance("A", PerfRead(0, 0, None, None)).status == "unknown"
