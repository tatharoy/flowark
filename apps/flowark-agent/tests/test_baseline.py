"""Comparison phrases ("than yesterday", "compared to last week") set the baseline, never the window of the run."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

import pytest

from flowark_agent.windowphrase import parse_baseline, parse_window_phrase

NOW = datetime(2026, 12, 2, 10, 0, tzinfo=UTC)


@pytest.mark.parametrize(
    ("question", "shift", "label"),
    [
        ("Is order placement slower than yesterday?", timedelta(days=1), "yesterday"),
        ("Is Product API slow compared to yesterday?", timedelta(days=1), "yesterday"),
        ("errors vs yesterday", timedelta(days=1), "yesterday"),
        ("Is it slower than before?", timedelta(days=1), "yesterday"),
        ("Is the response time worse compared with last week?", timedelta(days=7), "last week"),
        ("latency than last week", timedelta(days=7), "last week"),
    ],
)
def test_a_comparison_sets_the_baseline_and_not_the_window(
    question: str, shift: timedelta, label: str
) -> None:
    baseline = parse_baseline(question)
    assert baseline is not None and (baseline.shift, baseline.label) == (shift, label)
    assert parse_window_phrase(question, NOW) is None


def test_yesterday_as_the_subject_still_sets_the_window() -> None:
    assert parse_baseline("What happened yesterday?") is None
    phrase = parse_window_phrase("errors yesterday", NOW)
    assert phrase is not None and phrase.label == "yesterday (UTC)"


def test_the_window_phrase_and_the_baseline_can_both_be_in_one_question() -> None:
    question = "Is the last 30 minutes slower than yesterday?"
    phrase = parse_window_phrase(question, NOW)
    assert phrase is not None and phrase.label == "last 30 minutes"
    baseline = parse_baseline(question)
    assert baseline is not None and baseline.label == "yesterday"


async def test_a_comparison_between_two_time_frames_is_a_limitation_and_reads_nothing() -> None:
    """Decided: no baseline comparison; the answer asks the user to check each time frame on its own."""
    from evals.runner import base_tools
    from flowark_agent.adapters import ReplayAdapter
    from flowark_agent.config import AgentConfig
    from flowark_agent.harness import connectors, run_offline, run_request
    from flowark_agent.llm import FakeModel

    adapter = ReplayAdapter("Splunk", [])
    out = await run_offline(
        request=run_request(
            "Is order placement slower than yesterday?", connectors=connectors(("Splunk", ["search_logs"]))
        ),
        tool_responses=base_tools(),
        model=FakeModel({}, strict=False),
        adapters=[adapter],
        config=AgentConfig(),
    )
    assert out.answer["verdict"] == "unclear"
    assert "cannot compare two time frames" in out.answer["headline"]
    assert out.answer["systems"] == []
    assert any("yesterday" in f for f in out.answer["followUps"])
    assert out.of("clarify") == []
