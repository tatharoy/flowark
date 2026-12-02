"""Reduces tool output in code before a model sees it: counts and the first relevant lines, never whole logs."""

from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any

MAX_LINES = 8
MAX_LINE = 300
_ERROR_WORDS = (
    "error",
    "fail",
    "exception",
    "timeout",
    "refused",
    "denied",
    "5xx",
    " 500",
    " 502",
    " 503",
    " 504",
)


@dataclass
class Reduced:
    total: int
    failure_matches: int
    success_matches: int
    lines: list[str]
    truncated: bool


def row_text(row: dict[str, Any]) -> str:
    for key in ("message", "content", "_raw", "msg", "log", "line"):
        if isinstance(row.get(key), str):
            stamp = next((str(row[k]) for k in ("_time", "timestamp", "time", "@timestamp") if k in row), "")
            return f"{stamp} {row[key]}".strip()
    return json.dumps(row, ensure_ascii=False, sort_keys=True)


def reduce_rows(
    rows: list[dict[str, Any]],
    count: int | None,
    failure: list[str],
    success: list[str],
    truncated: bool = False,
) -> Reduced:
    texts = [row_text(r) for r in rows]
    fail_words = [w.lower() for w in failure] or list(_ERROR_WORDS)
    ok_words = [w.lower() for w in success]
    bad = [t for t in texts if any(w in t.lower() for w in fail_words)]
    good = [t for t in texts if ok_words and any(w in t.lower() for w in ok_words)]
    rest = [t for t in texts if t not in bad]
    chosen = (bad + rest)[:MAX_LINES]
    return Reduced(
        total=count if count is not None else len(rows),
        failure_matches=len(bad),
        success_matches=len(good),
        lines=[t[:MAX_LINE] for t in chosen],
        truncated=truncated or len(texts) > MAX_LINES,
    )
