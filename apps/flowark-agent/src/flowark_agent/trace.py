"""The agent trail of one run: every step as a span (model calls, Flowark API calls, subagents, tool calls and their attempts),
parent and child, with times, tokens and statuses. Sent once as the `trace` event when the run ends; nothing is stored.

Spans nest through a context variable: a span opened inside another (in the same task, or in a task started from it) becomes
its child, so the subagents that LangGraph runs in parallel keep their own tool calls under them. At logging level `full` the
spans carry masked, capped text (prompts, replies, the first rows of an answer); otherwise only times, tokens, commands and
statuses. A command is always masked, never carries a secret (keys travel in the environment).
"""

from __future__ import annotations

import asyncio
import json
import time
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from datetime import UTC, datetime
from typing import Any

from .masking import mask

MAX_TEXT = 4000
MAX_COMMAND = 2000
MAX_SPANS = 600
MAX_NAME = 200

# The span the current code runs in (a dict of the trail), or None at the top of the run.
CURRENT: ContextVar[dict[str, Any] | None] = ContextVar("flowark_trace_span", default=None)


class TraceRecorder:
    def __init__(
        self,
        level: str = "full",
        keep: Callable[[], tuple[str, ...]] = tuple,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.full = level == "full"
        self._keep = keep
        self._clock = clock
        self._t0 = clock()
        self.started_at = datetime.now(UTC)
        self.spans: list[dict[str, Any]] = []

    def _ms(self, at: float | None = None) -> int:
        return max(0, int(((at if at is not None else self._clock()) - self._t0) * 1000))

    def text(self, value: Any, limit: int = MAX_TEXT) -> str | None:
        """Masked, capped text at level full; None otherwise (the span then has no input or output)."""
        if not self.full or value is None:
            return None
        raw = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, default=str)
        return mask(raw, self._keep())[:limit] or None

    def command(self, argv: list[str]) -> str:
        """The command line as one string, masked (identifiers are kept, personal data is not), at every level."""
        line = " ".join(
            a if a and " " not in a and "'" not in a else "'" + a.replace("'", "'\\''") + "'" for a in argv
        )
        return mask(line, self._keep())[:MAX_COMMAND]

    def start(
        self, kind: str, name: str, *, parent: dict[str, Any] | None = None, **fields: Any
    ) -> dict[str, Any]:
        holder = parent if parent is not None else CURRENT.get()
        span: dict[str, Any] = {
            "id": f"s{len(self.spans) + 1}",
            "kind": kind,
            "name": name[:MAX_NAME] or kind,
            "startMs": self._ms(),
            "durationMs": 0,
            "status": "ok",
            "_t": self._clock(),
        }
        if holder is not None:
            span["parentId"] = holder["id"]
        span.update({k: v for k, v in fields.items() if v is not None})
        self.spans.append(span)
        return span

    def end(self, span: dict[str, Any], **fields: Any) -> None:
        span["durationMs"] = max(0, int((self._clock() - span["_t"]) * 1000))
        span.update({k: v for k, v in fields.items() if v is not None})

    @contextmanager
    def span(self, kind: str, name: str, **fields: Any) -> Iterator[dict[str, Any]]:
        """A span around a block: its children nest under it; a cancel or an exception is recorded, then raised again."""
        span = self.start(kind, name, **fields)
        token = CURRENT.set(span)
        try:
            yield span
        except asyncio.CancelledError:
            span["status"] = "cancelled"
            raise
        except Exception as exc:
            span["status"] = "failed"
            span.setdefault("error", f"{type(exc).__name__}: {exc}"[:500])
            raise
        finally:
            CURRENT.reset(token)
            self.end(span)

    def build(
        self,
        *,
        status: str,
        reason: str | None,
        tokens: tuple[int, int],
        cost: float,
        reads: int,
        reads_limit: int | None,
        time_limit_ms: int | None,
    ) -> dict[str, Any]:
        spans = [_clean(s) for s in self.spans]
        if len(spans) > MAX_SPANS:
            hidden = len(spans) - (MAX_SPANS - 1)
            spans = spans[: MAX_SPANS - 1] + [
                {"id": "more", "kind": "attempt", "name": f"{hidden} more steps not shown", "startMs": self._ms(),
                 "durationMs": 0, "status": "skipped"}
            ]  # fmt: skip
        data: dict[str, Any] = {
            "status": status,
            "startedAt": self.started_at.isoformat().replace("+00:00", "Z"),
            "durationMs": self._ms(),
            "tokens": {"input": tokens[0], "output": tokens[1]},
            "cost": round(cost, 6),
            "reads": reads,
            "level": "full" if self.full else "metadata",
            "spans": spans,
        }
        for key, value in (("reason", reason), ("readsLimit", reads_limit), ("timeLimitMs", time_limit_ms)):
            if value is not None:
                data[key] = value[:300] if isinstance(value, str) else value
        return data


def _clean(span: dict[str, Any]) -> dict[str, Any]:
    out = {k: v for k, v in span.items() if not k.startswith("_") and v is not None}
    for key, limit in (("error", 500), ("input", MAX_TEXT), ("output", MAX_TEXT), ("command", MAX_COMMAND)):
        if isinstance(out.get(key), str):
            out[key] = out[key][:limit]
    return out


def current() -> dict[str, Any] | None:
    return CURRENT.get()


def rows_sample(rows: list[dict[str, Any]] | None, limit: int = 3) -> list[dict[str, Any]]:
    return list(rows or [])[:limit]
