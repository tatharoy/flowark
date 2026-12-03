"""Follow the correlation id (docs/design/ai-agents.md section 4c).

People type any id: an order number, a customer number, a correlation id. The first query per system looks for it as typed (the
correlation field or free text in the message). The log lines found in the first systems usually carry the correlation id, a
structured field or text such as `corr=ui-zfsjp8yt`; the systems that returned nothing are then searched with that id, exactly.

Only correlation-named fields count (`correlationId`, `correlation_id`, `x-correlation-id`, `correlation.id`), plus the text forms
`corr=<token>`, `correlationId=<token>`, `correlation id: <token>`. A request id or trace id is not a correlation id here.
"""

from __future__ import annotations

import re
from collections import Counter
from dataclasses import dataclass
from typing import Any

_TOKEN = re.compile(r"[A-Za-z0-9._-]{6,64}")
_TEXT = re.compile(
    r"(?:\bcorr|\bcorrelation[ _-]?id|\bx-correlation-id)[\"']?\s*[=:]\s*[\"']?([A-Za-z0-9._-]{6,64})",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class Followed:
    """The correlation id to follow and the system whose lines carried it first."""

    correlation_id: str
    system_id: int


def _is_correlation_key(key: str) -> bool:
    flat = re.sub(r"[^a-z]", "", key.lower())
    return "correlation" in flat and flat.endswith("id")


def _clean(token: str) -> str:
    return token.rstrip(".-_,;")


def correlation_ids_of(row: dict[str, Any]) -> set[str]:
    """The distinct correlation ids one log row carries: from correlation-named fields and from the text of its fields."""
    found: set[str] = set()
    for key, value in row.items():
        if not isinstance(value, str):
            continue
        if _is_correlation_key(str(key)):
            token = value.strip()
            if _TOKEN.fullmatch(token):
                found.add(_clean(token))
            continue
        for match in _TEXT.finditer(value):
            token = _clean(match.group(1))
            if len(token) >= 6:
                found.add(token)
    return found


def pick_correlation_id(
    rows_by_system: dict[int, list[dict[str, Any]]], typed: str | None
) -> Followed | None:
    """The most frequent correlation id (counted once per row) that differs from the typed id; the first seen wins a tie.
    None when no row carries one, or the only one is the typed id itself (nothing to follow)."""
    wanted = (typed or "").strip().casefold()
    counts: Counter[str] = Counter()
    first_in: dict[str, int] = {}
    order: list[str] = []
    for system_id, rows in rows_by_system.items():
        for row in rows:
            for token in correlation_ids_of(row):
                if token.casefold() == wanted:
                    continue
                if token not in first_in:
                    first_in[token] = system_id
                    order.append(token)
                counts[token] += 1
    if not counts:
        return None
    best = max(order, key=lambda t: (counts[t], -order.index(t)))
    return Followed(best, first_in[best])
