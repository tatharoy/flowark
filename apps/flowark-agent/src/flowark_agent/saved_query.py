"""Running the query behind a library prompt (`RunRequest.savedQuery`): the query as it is through `run_panel_query`, at most
50 masked rows to the model, which writes the answer in plain words. The result has no status: `info`. A failed query or a
`problem` from the API is told as it is and nothing is made up.
"""

from __future__ import annotations

import time
from typing import Any

from pydantic import BaseModel, Field

from .context import VERSION, BudgetReachedError, RunContext, data_block, masked
from .contracts.adapter_schema import AdapterRequest
from .contracts.answer_schema import Answer
from .llm import ModelError
from .queries import NEEDS_PANEL_READ, compact_rows, query_problem
from .rules import plural

MAX_ROWS = 50
SUMMARY_MAX = 240
HEADLINE_MAX = 120
SYSTEM = "You answer a question from the rows a saved query returned. Say only what the rows show."


class SavedAnswerOut(BaseModel):
    headline: str = Field(min_length=1, max_length=600)
    summary: str = Field(min_length=1, max_length=1200)


def _cut(text: str, limit: int) -> str:
    text = " ".join(text.split())
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "…"


async def run_saved_query(ctx: RunContext) -> tuple[Answer, dict[str, Any]]:
    """The answer of a saved query run and its one finding; the caller emits them."""
    saved = ctx.request.savedQuery
    assert saved is not None  # the graph routes here only with a saved query
    ctx.identifier = saved.identifier
    query = (saved.query or "").strip()
    system_name = saved.systemName or saved.name
    notes: list[str] = []
    rows = 0
    duration = 0
    error: str | None = saved.problem
    headline = summary = ""
    sources: list[dict[str, Any]] = []
    tool = saved.tool or ""
    if error is None:
        error = "This prompt has no query to run." if not query or not tool else query_problem(query)
    if error is None:
        window = ctx.window or {
            "from": ctx.request.window.from_.isoformat().replace("+00:00", "Z"),
            "to": ctx.request.window.to.isoformat().replace("+00:00", "Z"),
        }
        connector = ctx.hub.connector(tool)
        if connector is not None and "run_panel_query" not in {c.value for c in connector.capabilities}:
            error = NEEDS_PANEL_READ.format(tool=tool)
        else:
            await ctx.emit(
                "progress", {"state": "started", "message": f"Running the query behind {saved.name}"[:300]}
            )
            started = time.monotonic()
            result = await ctx.hub.call(
                AdapterRequest.model_validate(
                    {
                        "version": VERSION,
                        "runId": ctx.run_id,
                        "stepId": "saved",
                        "operation": "run_panel_query",
                        "tool": tool,
                        "query": query,
                        "window": window,
                        "maxRows": MAX_ROWS,
                    }
                )
            )
            duration = result.durationMs or int((time.monotonic() - started) * 1000)
            if result.error:
                error = masked(result.error.message, ctx)
            else:
                found = list(result.rows or [])[:MAX_ROWS]
                rows = result.count if result.count is not None else len(found)
                sources.append({"tool": tool, "kind": "query"})
                headline, summary = await _words(ctx, saved.name, found, rows)
                if rows > MAX_ROWS or result.truncated:
                    notes.append(f"Only the first {len(found)} rows were used.")
    if saved.problem is not None:
        query = ""  # nothing ran
    if error is not None:
        error = _cut(error, 500)
        headline = _cut(error if saved.problem else "The saved query could not run.", HEADLINE_MAX)
        summary = _cut(error, SUMMARY_MAX)
    finding: dict[str, Any] = {
        "version": VERSION,
        "runId": ctx.run_id,
        "stepId": "saved",
        "systemId": saved.systemId or 0,  # the contract requires one; 0: the query is not about one system
        "systemName": system_name,
        "status": "info" if error is None else "unknown",
        "confidence": "confirmed" if error is None else "unknown",
        "summary": summary,
        "evidence": [plural(rows, "row")] if error is None else [],
        "sources": sources,
        "linkIds": [],
        "tokens": {"input": 0, "output": 0},
        "run": {
            "promptKey": saved.promptKey,
            "query": query,
            "rows": rows,
            "durationMs": duration,
            **({"error": error} if error else {}),
        },
    }
    notes += [n for n in ctx.hub.experimental if n not in notes]
    if ctx.window_label:
        notes.append(f"Window: {ctx.window_label}")
    answer: dict[str, Any] = {
        "version": VERSION,
        "runId": ctx.run_id,
        "verdict": "info" if error is None else "unclear",
        "headline": headline,
        "systems": [finding],
        "followUps": [],
        "assumptions": notes[:6],
    }
    named = {k: v for k, v in (("systemId", saved.systemId), ("identifier", saved.identifier)) if v}
    if named:
        if "identifier" in named:
            named["identifierRole"] = "any"
        answer["scope"] = {
            **named,
            "environmentId": ctx.request.environmentId,
            "window": ctx.window or ctx.request.window.model_dump(mode="json", by_alias=True),
        }
    return Answer.model_validate(answer), finding


async def _words(ctx: RunContext, name: str, found: list[dict[str, Any]], rows: int) -> tuple[str, str]:
    """The model's plain answer from the masked rows; a count in code when there is nothing to say or no model."""
    if not found:
        line = "The query returned no rows."
        return line, line
    fallback = f"The query returned {plural(rows, 'row')}."
    user = (
        f"Question: {masked(ctx.request.question, ctx)}\nThe saved query is called {name!r} and returned {plural(rows, 'row')}.\n"
        + data_block("rows", masked(compact_rows(found), ctx))
        + f"\n\nAnswer the question in plain words from these rows only, without calling anything good or bad. The headline is "
        f"at most {HEADLINE_MAX} characters, the summary at most {SUMMARY_MAX}. "
        'Reply with JSON: {"headline": "...", "summary": "..."}'
    )
    try:
        out = await ctx.structured(
            role="orchestrator",
            purpose="saved_query",
            system=SYSTEM,
            user=user,
            parse=SavedAnswerOut,
            budget=ctx.orchestrator_budget,
        )
    except (BudgetReachedError, ModelError) as exc:
        ctx.log.log("error", step="saved_query", status="fallback_answer", content=str(exc)[:300])
        out = None
    if out is None:
        return fallback, fallback
    return _cut(masked(out.headline, ctx), HEADLINE_MAX), _cut(masked(out.summary, ctx), SUMMARY_MAX)
