"""Time phrases in a question ("yesterday", "last 30 minutes", "since 09:30") as the window of the run.

The run window comes from the request (the user interface's time selector). A phrase in the question overrides it: the parsed
window is used for the Flowark queries, the adapter reads, `Answer.scope.window` and the assumptions ("Window: yesterday (UTC)").
No phrase: the run window, unchanged. Everything is UTC and relative to `now` (the end of the run window), so a run is replayable.

Recognised, first match wins in this order: `since HH:MM` (today), `last|past N minutes|hours|days`, `last hour`, `last day`,
`last week`, `yesterday` (the previous UTC day, 00:00 to 24:00), `this morning` (00:00 to 12:00 today, never later than now),
`today` (UTC midnight to now).
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import datetime, time, timedelta

MAX_DAYS = 365

_SINCE = re.compile(r"\bsince\s+(\d{1,2}):(\d{2})\b", re.IGNORECASE)
_LAST_N = re.compile(r"\b(?:last|past)\s+(\d{1,4})\s*(minutes?|mins?|hours?|hrs?|days?)\b", re.IGNORECASE)
_LAST_UNIT = re.compile(r"\b(?:last|past)\s+(hour|day|week)\b", re.IGNORECASE)
_YESTERDAY = re.compile(r"\byesterday\b", re.IGNORECASE)
_MORNING = re.compile(r"\bthis\s+morning\b", re.IGNORECASE)
_TODAY = re.compile(r"\btoday\b", re.IGNORECASE)


# "than yesterday", "compared to last week", "vs yesterday", "slower than before": a comparison names the BASELINE (the same window
# shifted back), never the window. "yesterday" as the subject ("what happened yesterday") still sets the window.
_COMPARE = re.compile(
    r"\b(?:than|compared\s+(?:to|with)|versus|vs\.?|against)\s+(?:the\s+)?"
    r"(yesterday|last\s+week|last\s+day|previous\s+day|previous\s+week|before|usual|normal|earlier|last\s+time)\b",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class Baseline:
    shift: timedelta
    label: str  # "yesterday" or "last week": how the row words the comparison


def parse_baseline(question: str) -> Baseline | None:
    """The comparison a question asks for ("slower than yesterday"): 24 h back, or 7 d for a week. None without one."""
    match = _COMPARE.search(question)
    if match is None:
        return None
    if "week" in match.group(1).lower():
        return Baseline(timedelta(days=7), "last week")
    return Baseline(timedelta(days=1), "yesterday")


@dataclass(frozen=True)
class WindowPhrase:
    start: datetime
    end: datetime
    label: str

    def as_window(self) -> dict[str, str]:
        return {"from": _iso(self.start), "to": _iso(self.end)}


def _iso(value: datetime) -> str:
    return value.isoformat().replace("+00:00", "Z")


def _midnight(moment: datetime) -> datetime:
    return datetime.combine(moment.date(), time(0, 0), tzinfo=moment.tzinfo)


def parse_window_phrase(question: str, now: datetime) -> WindowPhrase | None:
    """The window a phrase in `question` names, or None when there is no phrase. `now` must be timezone-aware (UTC).
    A comparison ("slower than yesterday") is not a window: it is left out here and read by `parse_baseline`."""
    question = _COMPARE.sub(" ", question)
    if match := _SINCE.search(question):
        hour, minute = int(match.group(1)), int(match.group(2))
        if hour < 24 and minute < 60:
            start = _midnight(now).replace(hour=hour, minute=minute)
            if start > now:
                start -= timedelta(days=1)
            return WindowPhrase(start, now, f"since {hour:02d}:{minute:02d} (UTC)")
    if match := _LAST_N.search(question):
        amount, unit = int(match.group(1)), match.group(2).lower()
        step = (
            timedelta(minutes=amount)
            if unit.startswith("m")
            else timedelta(hours=amount)
            if unit.startswith("h")
            else timedelta(days=amount)
        )
        if amount > 0 and step <= timedelta(days=MAX_DAYS):
            word = unit if amount != 1 else unit.rstrip("s")
            return WindowPhrase(now - step, now, f"last {amount} {word}")
    if match := _LAST_UNIT.search(question):
        unit = match.group(1).lower()
        step = {"hour": timedelta(hours=1), "day": timedelta(days=1), "week": timedelta(days=7)}[unit]
        return WindowPhrase(now - step, now, f"last {unit}")
    if _YESTERDAY.search(question):
        today = _midnight(now)
        return WindowPhrase(today - timedelta(days=1), today, "yesterday (UTC)")
    if _MORNING.search(question):
        today = _midnight(now)
        return WindowPhrase(today, min(now, today + timedelta(hours=12)), "this morning (UTC)")
    if _TODAY.search(question):
        return WindowPhrase(_midnight(now), now, "today (UTC)")
    return None
