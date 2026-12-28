"""Just enough reading of DQL text to tell code from strings and comments. Used by the query converter and the MCP adapter."""

from __future__ import annotations

import re

COMMENT_OR_STRING = re.compile(r'"(?:[^"\\]|\\.)*"|//[^\n]*|/\*.*?\*/', re.DOTALL)


def code_spans(query: str) -> list[tuple[int, int]]:
    """The (start, end) of every string and comment: a match starting inside one is not code."""
    return [(m.start(), m.end()) for m in COMMENT_OR_STRING.finditer(query)]


def blank_out(query: str) -> str:
    """The query with every string and comment replaced by spaces of the same length, so positions stay."""
    return COMMENT_OR_STRING.sub(lambda m: " " * len(m.group(0)), query)


def stages(query: str) -> list[str]:
    """The commands of a query, cut at the pipes that are not inside brackets, strings or comments."""
    code = blank_out(query)
    depth, start, out = 0, 0, []
    for i, char in enumerate(code):
        if char in "[({":
            depth += 1
        elif char in "])}":
            depth -= 1
        elif char == "|" and depth == 0:
            out.append(query[start:i])
            start = i + 1
    out.append(query[start:])
    return [s.strip() for s in out if s.strip()]
