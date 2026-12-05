"""Time phrases in the question become the run's window (M2g)."""

from __future__ import annotations

from datetime import UTC, datetime

import pytest

from flowark_agent.windowphrase import parse_window_phrase

NOW = datetime(2026, 12, 2, 15, 30, tzinfo=UTC)


def window(question: str) -> tuple[str, str, str] | None:
    phrase = parse_window_phrase(question, NOW)
    return None if phrase is None else (phrase.as_window()["from"], phrase.as_window()["to"], phrase.label)


@pytest.mark.parametrize(
    ("question", "expected"),
    [
        (
            "What happened to order ORD-F58611 yesterday?",
            ("2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z", "yesterday (UTC)"),
        ),
        ("Any errors today?", ("2026-12-02T00:00:00Z", "2026-12-02T15:30:00Z", "today (UTC)")),
        (
            "Errors this morning in Order Gateway",
            ("2026-12-02T00:00:00Z", "2026-12-02T12:00:00Z", "this morning (UTC)"),
        ),
        (
            "Show all errors for Fulfillment Worker in the last 30 minutes",
            ("2026-12-02T15:00:00Z", "2026-12-02T15:30:00Z", "last 30 minutes"),
        ),
        ("past 2 hours please", ("2026-12-02T13:30:00Z", "2026-12-02T15:30:00Z", "last 2 hours")),
        ("in the last 3 days", ("2026-11-29T15:30:00Z", "2026-12-02T15:30:00Z", "last 3 days")),
        ("in the last hour", ("2026-12-02T14:30:00Z", "2026-12-02T15:30:00Z", "last hour")),
        ("during the last week", ("2026-11-25T15:30:00Z", "2026-12-02T15:30:00Z", "last week")),
        ("errors since 09:15", ("2026-12-02T09:15:00Z", "2026-12-02T15:30:00Z", "since 09:15 (UTC)")),
        ("errors since 18:00", ("2026-12-01T18:00:00Z", "2026-12-02T15:30:00Z", "since 18:00 (UTC)")),
    ],
)
def test_should_parse_a_phrase_into_a_utc_window(question: str, expected: tuple[str, str, str]) -> None:
    assert window(question) == expected


def test_should_return_none_without_a_phrase() -> None:
    assert window("What happened to order ORD-F58611?") is None
    assert window("") is None


def test_should_cap_this_morning_at_now_when_it_is_still_morning() -> None:
    early = datetime(2026, 12, 2, 7, 0, tzinfo=UTC)
    phrase = parse_window_phrase("errors this morning", early)
    assert phrase is not None
    assert phrase.as_window()["to"] == "2026-12-02T07:00:00Z"


def test_should_ignore_a_nonsense_clock_or_amount() -> None:
    assert window("since 25:99") is None
    assert window("last 0 minutes") is None
    assert window("last 9999 days") is None


def test_should_use_the_singular_for_one_unit() -> None:
    assert window("last 1 hours") == ("2026-12-02T14:30:00Z", "2026-12-02T15:30:00Z", "last 1 hour")
