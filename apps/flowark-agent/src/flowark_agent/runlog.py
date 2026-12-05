"""Structured AI logging: one JSON line per step on stdout, keyed by run id. Nothing is stored.

Level (`agent.logging.level`): `off` writes nothing, `metadata` has no text, `full` adds masked and
size-capped prompts, replies and tool output.
"""

from __future__ import annotations

import json
import sys
from typing import Any, TextIO

from .contracts.log_entry_schema import LogEntry
from .masking import mask

MAX_CONTENT = 4000


class RunLogger:
    def __init__(
        self, run_id: str, level: str = "full", stream: TextIO | None = None, keep: tuple[str, ...] = ()
    ) -> None:
        self.run_id = run_id
        self.level = level
        self._stream = stream
        self._keep = keep

    @property
    def stream(self) -> TextIO:
        return self._stream or sys.stdout

    def log(
        self, kind: str, *, content: str | None = None, tokens: tuple[int, int] | None = None, **fields: Any
    ) -> None:
        if self.level == "off":
            return
        entry: dict[str, Any] = {
            "version": "flowark/v1",
            "runId": self.run_id,
            "kind": kind,
            "level": self.level,
            **{k: v for k, v in fields.items() if v is not None},
        }
        if tokens is not None:
            entry["tokens"] = {"input": tokens[0], "output": tokens[1]}
        if content is not None and self.level == "full":
            entry["content"] = mask(content, self._keep)[:MAX_CONTENT]
        validated = LogEntry.model_validate(entry)
        line = json.dumps(
            validated.model_dump(mode="json", by_alias=True, exclude_none=True), ensure_ascii=False
        )
        print(line, file=self.stream, flush=True)
