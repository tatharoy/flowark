"""A pasted Dynatrace query as a prompt in plain words (`POST /v1/queries/convert`), and trying one (`POST /v1/queries/test`).

The blanks are found here, in code, so the model cannot get them wrong: a service name Flowark knows becomes `{system}`, `{system2}`
or `{system3}`, a correlation id field `{correlationId}`, another id field `{id}`, only in quoted `==` comparisons; the same value
used twice is one blank. The model writes the steps, a name and a prompt from the query (never from its rows); words that do not
carry exactly the query's blanks are asked for once more and then made in code. Behaviour follows the mock's `convert.ts`.
"""

from __future__ import annotations

import json
import re
import time
import uuid
from dataclasses import dataclass
from typing import Any

from pydantic import BaseModel, Field, ValidationError

from .adapters import AdapterHub, AdapterRegistry
from .adapters.base import VERSION
from .config import AgentConfig
from .connector_test import _redact
from .context import SAFETY, data_block, extract_json
from .contracts.adapter_schema import AdapterRequest, AdapterResult
from .contracts.common_schema import Connector
from .contracts.queries_schema import QueryConvertRequest, QueryTestRequest
from .dql import COMMENT_OR_STRING, code_spans, stages
from .llm import ChatModel, ModelError
from .masking import mask
from .runlog import RunLogger

__all__ = [
    "convert",
    "convert_blanks",
    "fill_problem",
    "query_blanks",
    "query_problem",
    "stages",
    "test_query",
]

MAX_QUERY = 8000
SYSTEM_BLANKS = ("system", "system2", "system3")
QUERY_BLANKS = (*SYSTEM_BLANKS, "workflow", "id", "correlationId")
READ_SECONDS = 30
NOT_A_QUERY = "This is not a Dynatrace query. It should start with fetch or timeseries."
NEEDS_PANEL_READ = "{tool}: this connection does not allow running queries. Tick 'Run a dashboard panel query' in Settings, Connectors."

_STARTS = re.compile(r"(?:fetch|timeseries)\s", re.IGNORECASE)
_COMPARISON = re.compile(r'([\w.]+)\s*(==|!=|>=|<=|>|<)\s*("(?:[^"\\]|\\.)*"|\d[\w.]*)')
_QUERY_BLANK = re.compile(r'"\{(\w+)\}"')
_WORD_BLANK = re.compile(r"\{(\w+)\}")
_SERVICE_FIELD = re.compile(r"service\.name$", re.IGNORECASE)
_CORRELATION_FIELD = re.compile(r"correlation[._-]?id$", re.IGNORECASE)
_ID_FIELD = re.compile(r"[a-z][._-]?id$", re.IGNORECASE)
_OWN_TIME = re.compile(r"\b(?:from|timeframe)\s*:", re.IGNORECASE)


def query_problem(query: str) -> str | None:
    """Why this text is not a query Flowark may run, or None."""
    text = query.strip()
    if len(text) > MAX_QUERY:
        return f"A query is at most {MAX_QUERY:,} characters."
    return None if _STARTS.match(text) else NOT_A_QUERY


def query_blanks(query: str) -> list[str]:
    """The blanks of a query: only in quotes, since `by:{system}` is Dynatrace's own way to group by a field."""
    return list(dict.fromkeys(b for b in _QUERY_BLANK.findall(query) if b in QUERY_BLANKS))


def fill_problem(query: str) -> str | None:
    """Why a final query cannot run: a blank is still in it."""
    left = query_blanks(query)
    return f"The query still has the blank {{{left[0]}}} to fill in." if left else None


def _comparisons(query: str) -> list[re.Match[str]]:
    """Comparisons written as code: never ones inside a string or a comment."""
    spans = code_spans(query)
    return [m for m in _COMPARISON.finditer(query) if not any(a <= m.start() < b for a, b in spans)]


def _unquote(literal: str) -> str:
    return re.sub(r"\\(.)", r"\1", literal[1:-1]) if literal.startswith('"') else literal


@dataclass
class Blanked:
    query: str
    values: list[dict[str, Any]]
    notes: list[str]


def convert_blanks(source: str, systems: list[dict[str, Any]], choices: dict[str, str]) -> Blanked:
    query = source.strip()
    known = {str(s["serviceName"]) for s in systems if s.get("serviceName")}
    taken = query_blanks(query)
    free = [b for b in SYSTEM_BLANKS if b not in taken]
    id_left = "id" not in taken and "correlationId" not in taken
    matches = _comparisons(query)
    seen: dict[str, dict[str, Any]] = {}
    assigned: dict[str, str] = {}
    # `==` first: a value that also appears after `!=` is still offered a blank
    for m in sorted(matches, key=lambda m: m.group(2) != "=="):
        field, operator, literal = m.groups()
        quoted = literal.startswith('"')
        value = _unquote(literal)
        if value in seen or _QUERY_BLANK.fullmatch(literal):
            continue
        is_system = bool(_SERVICE_FIELD.search(field)) and value in known
        if not quoted or operator != "==" or not value:
            options = ["fixed"]
        else:
            options = ["system", "fixed"] if is_system else ["id", "correlationId", "fixed"]
        if is_system:
            suggested = "system"
        elif "id" not in options:
            suggested = "fixed"
        elif _CORRELATION_FIELD.search(field):
            suggested = "correlationId"
        elif _ID_FIELD.search(field):
            suggested = "id"
        else:
            suggested = "fixed"
        picked = choices.get(value)
        choice = picked if picked in options else suggested
        if choice not in options:
            choice = "fixed"
        if choice == "system":
            if free:
                assigned[value] = free.pop(0)
            else:
                choice = "fixed"
        elif choice in ("id", "correlationId"):
            if id_left:
                assigned[value], id_left = choice, False
            else:
                choice = "fixed"
        seen[value] = {"value": value, "field": field, "choice": choice, "options": options, "at": m.start()}
    for m in reversed(matches):
        if (
            m.group(2) == "=="
            and m.group(3).startswith('"')
            and (blank := assigned.get(_unquote(m.group(3))))
        ):
            query = query[: m.start(3)] + f'"{{{blank}}}"' + query[m.end(3) :]
    values = [
        {k: v for k, v in item.items() if k != "at"} for item in sorted(seen.values(), key=lambda i: i["at"])
    ]
    notes: list[str] = []
    if _OWN_TIME.search(COMMENT_OR_STRING.sub(" ", query)):
        notes.append("The query sets its own time range, so the time chosen in AI Assist is not used.")
    unknown = next(
        (v for v in values if _SERVICE_FIELD.search(v["field"]) and "system" not in v["options"]), None
    )
    if unknown:
        notes.append(
            f'Flowark knows no system with the service name "{unknown["value"]}", so it stays fixed.'
        )
    return Blanked(query, values, notes)


# --- words made in code ------------------------------------------------------------------------------------------


def _plain(condition: str) -> str:
    text = condition.replace('"', "")
    for pattern, words in ((r"\s*==\s*", " is "), (r"\s*!=\s*", " is not "), (r"\s*>=?\s*", " is above "),
                           (r"\s*<=?\s*", " is below ")):  # fmt: skip
        text = re.sub(pattern, words, text)
    return text


def _source_of(text: str) -> str:
    return next((words for key, words in (("problems", "open problems"), ("spans", "requests"), ("logs", "logs"))
                 if key in text), "measurements")  # fmt: skip


def _step_words(stage: str) -> str:
    found = re.match(r"\w+", stage)
    command = found.group(0).lower() if found else ""
    rest = stage[len(command) :].strip()
    by = re.search(r"\bby\s*:\s*\{?([^},]+)", rest)
    if command in ("fetch", "timeseries"):
        return f"Reads {_source_of(stage)}"
    if command == "filter":
        return (
            "Keeps only the ones without a match"
            if re.search(r"isNull\(", rest, re.IGNORECASE)
            else f"Keeps the ones where {_plain(rest)}"
        )
    if command in ("lookup", "join"):
        service = re.search(r'service\.name\s*==\s*"([^"]*)"', rest)
        on = re.search(r"(?:sourceField|on)\s*:\s*\{?([\w.]+)", rest)
        return (f"Matches them with the {_source_of(rest)}" + (f" of {service.group(1)}" if service else "")
                + (f", by {on.group(1)}" if on else ""))  # fmt: skip
    if command == "summarize":
        return ("Counts them" if "count(" in rest else "Works out the totals") + (
            f" by {by.group(1).strip()}" if by else ""
        )
    if command == "sort":
        return "Sorts them" + (", highest first" if re.search("desc", rest, re.IGNORECASE) else "")
    if command == "limit":
        return f"Keeps the first {rest}"
    return f"Works out extra values ({command})"


def _braces(text: str) -> set[str]:
    return set(_WORD_BLANK.findall(text))


def fallback_words(query: str, again: bool) -> tuple[str, str]:
    """(name, text) made in code, with exactly the query's blanks."""
    who = list(dict.fromkeys(re.findall(r'service\.name\s*==\s*"([^"]*)"', query, re.IGNORECASE)))
    blanks = query_blanks(query)
    first = who[0] if who else "the product"
    about = (
        " for correlation id {correlationId}"
        if "correlationId" in blanks
        else " for {id}"
        if "id" in blanks
        else ""
    )
    errors = bool(re.search("error|fail|exception", query, re.IGNORECASE))
    slow = bool(re.search("duration|response[._]?time|latency", query, re.IGNORECASE))
    grouped = bool(re.search(r"\bby\s*:", query, re.IGNORECASE))
    if len(who) > 1 and re.search(r"\bisNull\(", query, re.IGNORECASE):
        name, one, two = ("Requests that never arrived", f"Which requests went through {first} but never reached {who[1]}{about}?",
                          f"Show the requests of {first} that {who[1]} never received{about}.")  # fmt: skip
    elif len(who) > 1:
        both = f"{', '.join(who[:-1])} and {who[-1]}"
        name, one, two = ("Systems compared", f"What happened between {both}{about}?",
                          f"Compare {', '.join(who[:-1])} with {who[-1]}{about}.")  # fmt: skip
    elif slow:
        name, one, two = ("Longest requests", f"Which requests of {first} take longest{about}?",
                          f"Show the slowest requests of {first}{about}.")  # fmt: skip
    elif errors and grouped:
        name, one, two = ("Most common errors", f"Which errors does {first} log most{about}? Count them by type.",
                          f"Show the most common errors of {first}{about}, counted by type.")  # fmt: skip
    elif errors:
        name, one, two = (
            "Error messages",
            f"Which errors did {first} log{about}?",
            f"Show the errors of {first}{about}.",
        )
    else:
        name, one, two = ("Log story of one id" if about else "What was logged", f"What did {first} log{about}?",
                          f"Show what {first} logged{about}.")  # fmt: skip
    text = two if again else one
    if _braces(text) != set(blanks):  # a blank the sentence did not take: name them all
        listed = " and ".join(f"{{{b}}}" for b in blanks)
        text = "Run the saved query" + (f" for {listed}" if listed else "") + "."
    return name, text


# --- the model's words -------------------------------------------------------------------------------------------


class WordsOut(BaseModel):
    steps: list[str] = Field(min_length=1, max_length=12)
    name: str = Field(min_length=1, max_length=80)
    text: str = Field(min_length=1, max_length=2000)


def _words_problem(words: WordsOut, blanks: list[str]) -> str | None:
    found = _braces(words.text)
    if found != set(blanks):
        listed = ", ".join(f"{{{b}}}" for b in blanks) or "no blank at all"
        return f"the text must contain exactly these blanks: {listed}"
    return None


async def _ask_words(
    model: ChatModel, model_name: str, query: str, blanks: list[str], again: bool, log: RunLogger
) -> WordsOut | None:
    listed = ", ".join(f"{{{b}}}" for b in blanks) or "none"
    user = (
        "A person saved a Dynatrace query. Describe it for people who do not read DQL. Do not change the query.\n"
        + data_block("query", mask(query))
        + f"\n\nBlanks in the query: {listed}. Write `steps` (what the query does, one short sentence each), `name` (at most "
        "80 characters) and `text` (the question a person would ask, containing exactly these blanks, each as written, and no "
        "other word in braces)."
        + (" Use other words than the obvious ones." if again else "")
        + ' Reply with JSON: {"steps": ["..."], "name": "...", "text": "..."}'
    )
    prompt = user
    for attempt in range(2):
        reply = await model.complete(
            model=model_name,
            purpose="convert",
            system=f"You describe queries of a read-only investigation tool.\n\n{SAFETY}",
            user=prompt,
        )
        log.log(
            "model_call",
            agent="orchestrator",
            model=model_name,
            step="convert",
            content=f"{prompt}\n---\n{reply.text}",
        )
        try:
            words = WordsOut.model_validate(extract_json(reply.text))
            if (problem := _words_problem(words, blanks)) is None:
                return words
        except (ValueError, ValidationError) as exc:
            problem = str(exc)[:600]
        if attempt == 0:
            prompt = f"{user}\n\nYour previous reply was not valid: {problem}\nReply again with a single valid JSON object."
    return None


# --- the two endpoints -------------------------------------------------------------------------------------------


async def run_query(
    query: str,
    connector: Connector,
    window: Any,
    registry: AdapterRegistry,
    config: AgentConfig,
    log: RunLogger,
    *,
    max_rows: int,
) -> AdapterResult | str:
    """One guarded run of a query as `run_panel_query`; a sentence when it could not run. Errors never carry a secret."""
    if "run_panel_query" not in {c.value for c in connector.capabilities}:
        return NEEDS_PANEL_READ.format(tool=connector.tool)
    run_id = log.run_id
    hub = AdapterHub(
        run_id=run_id, registry=registry, connectors=[connector], config=config, logger=log, reads_limit=1,
        deadline=time.monotonic() + READ_SECONDS,
    )  # fmt: skip
    result = await hub.call(
        AdapterRequest.model_validate(
            {
                "version": VERSION,
                "runId": run_id,
                "operation": "run_panel_query",
                "tool": connector.tool,
                "query": query,
                "window": window.model_dump(mode="json", by_alias=True),
                "maxRows": max_rows,
            }
        )
    )
    if result.error is not None:
        return _redact(result.error.message, connector)[:1000] or f"{connector.tool}: the query failed"
    return result


async def convert(
    body: QueryConvertRequest, registry: AdapterRegistry, model: ChatModel, config: AgentConfig
) -> dict[str, Any]:
    source = body.query.strip()
    if problem := query_problem(source):
        return {"error": problem}
    log = RunLogger(f"convert-{uuid.uuid4().hex[:12]}", config.logging.level)
    ran = await run_query(
        source, body.connector, body.window, registry, config, log, max_rows=1
    )  # rows are discarded
    if isinstance(ran, str):
        return {"error": ran}
    systems = [s.model_dump(exclude_none=True) for s in body.systems or []]
    blanked = convert_blanks(source, systems, dict(body.choices or {}))
    blanks = query_blanks(blanked.query)
    again = bool(body.again)
    words: WordsOut | None = None
    notes = list(blanked.notes)
    try:
        words = await _ask_words(model, config.models.orchestrator, blanked.query, blanks, again, log)
    except ModelError as exc:
        log.log("error", step="convert", status="model_error", content=str(exc)[:300])
        notes.append("The AI could not be reached, so these words were made without it. Check them.")
    if words is None:
        name, text = fallback_words(blanked.query, again)
        steps = [_step_words(s) for s in stages(source)]
    else:
        name, text, steps = words.name.strip(), words.text.strip(), [s.strip()[:200] for s in words.steps]
    return {
        "name": name,
        "text": text,
        "source": source,
        "query": blanked.query,
        "steps": steps,
        "notes": notes,
        "values": blanked.values,
    }


async def test_query(
    body: QueryTestRequest, registry: AdapterRegistry, config: AgentConfig
) -> dict[str, Any]:
    query = body.query.strip()
    if not _STARTS.match(query):  # a final query may be longer than a pasted one: the values are in it
        return {"error": NOT_A_QUERY}
    if problem := fill_problem(query):
        return {"error": problem}
    log = RunLogger(f"test-{uuid.uuid4().hex[:12]}", config.logging.level)
    ran = await run_query(query, body.connector, body.window, registry, config, log, max_rows=50)
    if isinstance(ran, str):
        return {"error": ran}
    return {"rows": ran.count if ran.count is not None else len(ran.rows or []), "durationMs": ran.durationMs}


def compact_rows(rows: list[dict[str, Any]], limit: int = 12_000) -> str:
    """Rows as JSON lines, cut at `limit` characters."""
    out, used = [], 0
    for row in rows:
        line = json.dumps(row, ensure_ascii=False, default=str)[:600]
        if used + len(line) > limit:
            break
        out.append(line)
        used += len(line) + 1
    return "\n".join(out)
