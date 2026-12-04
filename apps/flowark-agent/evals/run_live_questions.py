"""Asks the live Flowark API every question of `live_questions.json` and prints what came back.

For each question: `POST /api/v1/products/{id}/ask` (the SSE stream the web app reads), then `POST /investigations` for the
scope of the answer (the same request the Manual search form would send), and a comparison of the two (parity: every system and
link of Manual search has a row, every row is in Manual search). One block per question (verdict, headline, one-line rows with
their length, tokens, reads, parity, expectations) and a final table.

It needs no model key (the API and the agent service hold it), writes nothing to any tool (the questions are reads), and is not part
of CI. The catalog is `docs/design/ai-assist-test-questions.md`.

    FLOWARK_PRODUCT_ID=11 FLOWARK_ENVIRONMENT_ID=5 uv run python -m evals.run_live_questions

Environment:
  FLOWARK_API_URL         the API, default http://localhost:8090
  FLOWARK_PRODUCT_ID      required; FLOWARK_ENVIRONMENT_ID required
  FLOWARK_QUESTION_IDS    optional, comma separated, for example A1,A2,D1
  FLOWARK_TRACES          0 when the vendor's traces are not read (Datadog without APM): questions that need traces expect
                          "Not checked" instead of a latency answer. Default 1.
  FLOWARK_WINDOW_HOURS    how far back the window starts, default 24
  FLOWARK_ORDER_IDS       the ids the questions use, `name=value` pairs separated by commas; unnamed ones keep the defaults below
                          (success_order, failed_order, stock_order, correlation_id, refund_id, unknown_order, created_order)
"""

from __future__ import annotations

import json
import os
import re
import sys
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import httpx

QUESTIONS = Path(__file__).resolve().parent / "live_questions.json"
DEFAULT_API = "http://localhost:8090"
DEFAULT_IDS = {
    "success_order": "ORD-F58611",  # a clean order
    "stock_order": "ORD-FE70B9",  # out of stock, 409
    "failed_order": "ORD-5ACEE4",  # quantity 25: warehouse limit
    "correlation_id": "gen-134521-5-order",
    "refund_id": "RFD-64E2CF",
    "unknown_order": "ORD-DOESNOTEXIST",
    "created_order": "ORD-88213",
}
DEFAULT_MAX_SUMMARY = 110
LONG_QUESTION = "What happened to order ORD-F58611? " * 80  # more than 2,000 characters
STOP_AT = {"clarify"}  # the stream waits for an answer after these: stop reading


# --- the catalog -----------------------------------------------------------------------------------------------


def load_questions(path: Path = QUESTIONS) -> list[dict[str, Any]]:
    data = json.loads(path.read_text(encoding="utf-8"))
    return data  # type: ignore[no-any-return]


def order_ids(env: str | None = None) -> dict[str, str]:
    """The ids the questions use: the defaults, overridden by `FLOWARK_ORDER_IDS` (`name=value,name=value`)."""
    ids = dict(DEFAULT_IDS)
    for pair in (env if env is not None else os.environ.get("FLOWARK_ORDER_IDS", "")).split(","):
        if "=" in pair:
            name, value = pair.split("=", 1)
            if name.strip() and value.strip():
                ids[name.strip()] = value.strip()
    return ids


def render(question: dict[str, Any], ids: dict[str, str]) -> str:
    """The text to ask: placeholders like {success_order} filled in, or the generated long text."""
    if question.get("generate") == "long":
        return LONG_QUESTION
    return re.sub(r"\{(\w+)\}", lambda m: ids.get(m.group(1), m.group(0)), str(question["text"]))


def without_traces(questions: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """For a vendor whose traces are not read (Datadog without APM): a question marked `needs: traces` keeps its text but is
    judged by `expectWithoutTraces` (the honest answer: Not checked, links only) instead of `expect`."""
    return [
        {**q, "expect": q.get("expectWithoutTraces", q.get("expect"))} if q.get("needs") == "traces" else q
        for q in questions
    ]


def selected(questions: list[dict[str, Any]], only: str | None) -> list[dict[str, Any]]:
    wanted = {q.strip().upper() for q in (only or "").split(",") if q.strip()}
    return [q for q in questions if not wanted or q["id"].upper() in wanted]


# --- the stream -------------------------------------------------------------------------------------------------


def parse_sse(text: str) -> list[dict[str, Any]]:
    """The events of an SSE body: each block's `data:` line is the whole event JSON."""
    events: list[dict[str, Any]] = []
    for block in text.split("\n\n"):
        events += _block_events(block.split("\n"))
    return events


def _block_events(lines: list[str]) -> list[dict[str, Any]]:
    out = []
    for line in lines:
        if line.startswith("data:"):
            try:
                parsed = json.loads(line[5:])
            except json.JSONDecodeError:
                continue
            if isinstance(parsed, dict) and "type" in parsed:
                out.append(parsed)
    return out


def pick_answer(clarify: dict[str, Any], step: str) -> dict[str, Any]:
    """The clarification answer body for a scripted step: "first" (the first button), "text:<words>" (Something else) or an option id."""
    base = {"version": "flowark/v1", "runId": clarify.get("runId")}
    if step.startswith("text:"):
        return {**base, "optionId": "other", "text": step[5:]}
    if step == "first":
        return {**base, "optionId": clarify["options"][0]["id"]}
    return {**base, "optionId": step}


def stream_ask(
    client: httpx.Client,
    base: str,
    product: str,
    body: dict[str, Any],
    answers: list[str] | None = None,
) -> tuple[int, list[dict[str, Any]], str]:
    """POST /ask. Returns (HTTP status, events, error text). At a clarification the stream waits for us: with scripted `answers`
    each is posted to `/ask/{runId}/clarification` and reading goes on; without, reading stops there."""
    events: list[dict[str, Any]] = []
    pending = list(answers or [])
    url = f"{base}/api/v1/products/{product}/ask"
    with client.stream("POST", url, json=body, headers={"Accept": "text/event-stream"}) as response:
        if response.status_code >= 400:
            response.read()
            return response.status_code, events, response.text[:300]
        buffer: list[str] = []
        for line in response.iter_lines():
            if line:
                buffer.append(line)
                continue
            found = _block_events(buffer)
            events += found
            buffer = []
            stop = False
            for event in found:
                if event["type"] != "clarify":
                    continue
                if not pending:
                    stop = True  # nobody to answer: the stream would wait for us
                    continue
                clarify = {**event["data"], "runId": event.get("runId")}
                client.post(
                    f"{base}/api/v1/products/{product}/ask/{clarify['runId']}/clarification",
                    json=pick_answer(clarify, pending.pop(0)),
                )
            if stop:
                break
        events += _block_events(buffer)
    return 200, events, ""


# --- what Manual search would show ----------------------------------------------------------------------------


def investigation_body(scope: dict[str, Any] | None, environment_id: int) -> dict[str, Any] | None:
    """The `/investigations` request Manual search would send for the scope of the answer (None when the scope names nothing)."""
    if not scope or not (scope.get("identifier") or scope.get("workflowId") or scope.get("systemId")):
        return None
    window = scope.get("window") or {}
    body: dict[str, Any] = {"environmentId": scope.get("environmentId") or environment_id}
    if window:
        body["timeFrom"], body["timeTo"] = window["from"], window["to"]
    if scope.get("identifier"):
        body["identifier"] = scope["identifier"]
        role = scope.get("identifierRole") or "any"
        if role == "any":
            body["searchAnywhere"] = True
        else:
            body["identifierRole"] = role
    for key in ("workflowId", "systemId"):
        if scope.get(key):
            body[key] = scope[key]
    return body


@dataclass
class Parity:
    links: int = 0
    manual_systems: list[str] = field(default_factory=list)
    agent_only: list[str] = field(default_factory=list)  # rows Manual search has no system for
    manual_only: list[str] = field(default_factory=list)  # Manual search systems without a row

    @property
    def ok(self) -> bool:
        return not self.agent_only and not self.manual_only


def parity(answer: dict[str, Any], investigation: dict[str, Any]) -> Parity:
    """Systems and links of Manual search against the rows of the answer, by system name."""
    links = investigation.get("links") or []
    manual = (
        {x["systemName"] for x in links}
        | {x["systemName"] for x in investigation.get("healthRows") or []}
        | {x["systemName"] for x in investigation.get("systems") or []}
    )
    rows = {r["systemName"] for r in answer.get("systems") or []}
    if not manual and investigation.get("aggregatedLink"):
        # Manual search mode B (an id alone): one aggregated link and no per-system table, so there is nothing to compare rows with.
        return Parity(links=1, manual_systems=[], agent_only=[], manual_only=[])
    return Parity(
        links=len(links) + (1 if investigation.get("aggregatedLink") else 0),
        manual_systems=sorted(manual),
        agent_only=sorted(rows - manual),
        manual_only=sorted(manual - rows),
    )


# --- expectations -----------------------------------------------------------------------------------------------


def check_expectations(
    expect: dict[str, Any] | None,
    answer: dict[str, Any] | None,
    events: list[dict[str, Any]],
    http: int = 200,
) -> list[str]:
    """The failed expectations (empty = pass). Every answer must have a headline and one short line per row."""
    expect = expect or {}
    bad: list[str] = []
    if "httpStatus" in expect:
        if http != expect["httpStatus"]:
            bad.append(f"HTTP {http}, expected {expect['httpStatus']}")
        return bad
    types = [e["type"] for e in events]
    if "clarify" in expect:
        if bool(expect["clarify"]) != ("clarify" in types):
            bad.append(f"clarify {'expected' if expect['clarify'] else 'not expected'}")
        if expect["clarify"] and answer is None:
            return bad
    if "clarifications" in expect and types.count("clarify") != expect["clarifications"]:
        bad.append(f"{types.count('clarify')} clarifying questions, expected {expect['clarifications']}")
    if "minClarifications" in expect and types.count("clarify") < expect["minClarifications"]:
        bad.append(
            f"{types.count('clarify')} clarifying questions, expected at least {expect['minClarifications']}"
        )
    if answer is None:
        if "clarify" not in types:
            fallback = next((e["data"] for e in events if e["type"] == "fallback"), None)
            bad.append(f"no answer ({fallback['reason'] if fallback else 'no fallback either'})")
        return bad
    if expect.get("headline", True) and not str(answer.get("headline") or "").strip():
        bad.append("the headline is empty")
    if "verdict" in expect and answer.get("verdict") != expect["verdict"]:
        bad.append(f"verdict {answer.get('verdict')!r}, expected {expect['verdict']!r}")
    if "headlineContains" in expect and expect["headlineContains"].lower() not in answer["headline"].lower():
        bad.append(f"the headline lacks {expect['headlineContains']!r}")
    rows = {r["systemName"]: r for r in answer.get("systems") or []}
    for name, status in (expect.get("statuses") or {}).items():
        if name not in rows:
            bad.append(f"no row for {name}")
        elif rows[name]["status"] != status:
            bad.append(f"{name} is {rows[name]['status']}, expected {status}")
    for needle, statuses in (expect.get("forbidden") or {}).items():
        for name, row in rows.items():
            if needle.lower() in name.lower() and row["status"] in statuses:
                bad.append(f"{name} is {row['status']}")
    limit = expect.get("maxSummary", DEFAULT_MAX_SUMMARY)
    for name, row in rows.items():
        summary = row.get("summary") or ""
        if len(summary) > limit or "\n" in summary:
            bad.append(f"{name}: the row is not one short line ({len(summary)} characters)")
    summaries = [str(r.get("summary") or "") for r in rows.values()]
    if "minRows" in expect and len(rows) < expect["minRows"]:
        bad.append(f"{len(rows)} rows, expected at least {expect['minRows']}")
    if "exactRows" in expect and len(rows) != expect["exactRows"]:
        bad.append(f"{len(rows)} rows ({', '.join(rows)}), expected exactly {expect['exactRows']}")
    if "minReads" in expect:
        reads = next((e["data"].get("reads", 0) for e in events if e["type"] == "usage"), 0)
        if reads < expect["minReads"]:
            bad.append(f"{reads} reads, expected at least {expect['minReads']}")
    if "summaryContains" in expect and not any(
        expect["summaryContains"].lower() in t.lower() for t in summaries
    ):
        bad.append(f"no row says {expect['summaryContains']!r}")
    if "rowsLack" in expect and any(expect["rowsLack"].lower() in t.lower() for t in summaries):
        bad.append(f"a row says {expect['rowsLack']!r}")
    if (
        "headlineNotContains" in expect
        and expect["headlineNotContains"].lower() in answer["headline"].lower()
    ):
        bad.append(f"the headline says {expect['headlineNotContains']!r}")
    text = json.dumps(answer, ensure_ascii=False)
    for needle in expect.get("answerLacks") or []:
        if needle in text:
            bad.append(f"the answer contains {needle!r}")
    return bad


# --- one question -----------------------------------------------------------------------------------------------


@dataclass
class Result:
    id: str
    group: str
    text: str
    http: int = 200
    events: list[dict[str, Any]] = field(default_factory=list)
    error: str = ""
    answer: dict[str, Any] | None = None
    usage: dict[str, Any] | None = None
    fallback: dict[str, Any] | None = None
    clarify: dict[str, Any] | None = None
    clarifications: list[dict[str, Any]] = field(default_factory=list)
    parity: Parity | None = None
    parity_error: str = ""
    failures: list[str] = field(default_factory=list)

    @property
    def passed(self) -> bool:
        return not self.failures and not self.error


def summarise(result: Result) -> None:
    for event in result.events:
        data = event.get("data")
        if event["type"] == "answer":
            result.answer = data
        elif event["type"] == "usage":
            result.usage = data
        elif event["type"] == "fallback":
            result.fallback = data
        elif event["type"] == "clarify":
            result.clarify = data
            result.clarifications.append(data)


def ask_one(
    client: httpx.Client,
    base: str,
    product: str,
    environment_id: int,
    hours: int,
    question: dict[str, Any],
    ids: dict[str, str],
) -> Result:
    text = render(question, ids)
    result = Result(question["id"], question.get("group", ""), text)
    start = datetime.now(UTC) - timedelta(hours=hours)
    body = {
        "question": text,
        "environmentId": environment_id,
        "timeFrom": start.strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    try:
        result.http, result.events, result.error = stream_ask(
            client, base, product, body, question.get("answers")
        )
    except httpx.HTTPError as exc:
        result.error = f"{exc.__class__.__name__}: {exc}"[:300]
        return result
    summarise(result)
    if result.answer is not None:
        request = investigation_body(result.answer.get("scope"), environment_id)
        if request is not None:
            try:
                response = client.post(f"{base}/api/v1/products/{product}/investigations", json=request)
                if response.status_code >= 400:
                    result.parity_error = f"investigations HTTP {response.status_code}"
                else:
                    result.parity = parity(result.answer, response.json())
            except httpx.HTTPError as exc:
                result.parity_error = f"{exc.__class__.__name__}"
    expected_http = (question.get("expect") or {}).get("httpStatus")
    if result.http >= 400 and expected_http is None:
        result.error = result.error or f"HTTP {result.http}"
    else:
        result.error = "" if expected_http is not None else result.error
    result.failures = check_expectations(question.get("expect"), result.answer, result.events, result.http)
    return result


# --- printing ---------------------------------------------------------------------------------------------------


def format_block(result: Result) -> str:
    lines = [f"=== {result.id} [{result.group}] {result.text[:160]}"]
    if result.error:
        lines.append(f"  ERROR: {result.error}")
    if result.fallback:
        lines.append(
            f"  FALLBACK: {result.fallback.get('reason')}: {str(result.fallback.get('message'))[:120]}"
        )
    for c in result.clarifications:
        lines.append(
            f"  CLARIFY {c.get('index', 1)}/{c.get('max', 1)}: {c['question']} {[o['label'] for o in c.get('options', [])]}"
        )
    if result.answer:
        a = result.answer
        lines.append(f"  verdict: {a.get('verdict')} | headline: {a['headline']}")
        if a.get("flow"):
            lines.append(f"  flow: {a['flow']}")
        if a.get("assumptions"):
            lines.append(f"  assumptions: {a['assumptions']}")
        for row in a.get("systems") or []:
            summary = row.get("summary") or ""
            lines.append(
                f"    {row['systemName']:<22} {row['status']:<14} {row.get('confidence', ''):<9} "
                f"({len(summary):3d}) {summary}"
            )
    if result.usage:
        total = result.usage.get("total") or {}
        lines.append(
            f"  tokens: {total.get('input', 0)} in / {total.get('output', 0)} out | reads: {result.usage.get('reads')}"
            f" | agents: {[a['agent'] for a in result.usage.get('agents') or []]}"
        )
    if result.parity:
        p = result.parity
        lines.append(
            f"  parity: {'OK' if p.ok else 'DIFFERS'} (Manual search: {len(p.manual_systems)} systems, {p.links} links)"
        )
        if p.agent_only:
            lines.append(f"    rows not in Manual search: {p.agent_only}")
        if p.manual_only:
            lines.append(f"    Manual search systems without a row: {p.manual_only}")
    elif result.parity_error:
        lines.append(f"  parity: not checked ({result.parity_error})")
    lines.append(
        "  expectations: PASS" if result.passed else f"  expectations: FAIL {result.failures or result.error}"
    )
    return "\n".join(lines)


def format_table(results: list[Result]) -> str:
    header = f"{'id':<5} {'verdict':<8} {'rows':>4} {'tokens':>8} {'reads':>5} {'parity':<8} result"
    rows = [header, "-" * len(header)]
    for r in results:
        total = (r.usage or {}).get("total") or {}
        tokens = total.get("input", 0) + total.get("output", 0)
        verdict = (r.answer or {}).get("verdict") or ("clarify" if r.clarify else "-")
        par = "-" if r.parity is None else ("ok" if r.parity.ok else "differs")
        rows.append(
            f"{r.id:<5} {str(verdict):<8} {len((r.answer or {}).get('systems') or []):>4} {tokens:>8} "
            f"{(r.usage or {}).get('reads', '-')!s:>5} {par:<8} {'PASS' if r.passed else 'FAIL'}"
        )
    passed = sum(1 for r in results if r.passed)
    rows.append(f"{passed} of {len(results)} questions met their expectations")
    return "\n".join(rows)


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[union-attr]  # the answers hold arrows and quotes; a Windows console is cp1252
    product = os.environ.get("FLOWARK_PRODUCT_ID")
    environment = os.environ.get("FLOWARK_ENVIRONMENT_ID")
    if not product or not environment:
        print(
            "Set FLOWARK_PRODUCT_ID and FLOWARK_ENVIRONMENT_ID (and FLOWARK_API_URL, default "
            + DEFAULT_API
            + ")."
        )
        return 2
    base = os.environ.get("FLOWARK_API_URL", DEFAULT_API).rstrip("/")
    hours = int(os.environ.get("FLOWARK_WINDOW_HOURS", "24"))
    ids = order_ids()
    loaded = load_questions()
    if os.environ.get("FLOWARK_TRACES", "1") == "0":
        loaded = without_traces(loaded)
    questions = selected(loaded, os.environ.get("FLOWARK_QUESTION_IDS"))
    results: list[Result] = []
    with httpx.Client(timeout=httpx.Timeout(300.0, connect=10.0)) as client:
        for question in questions:
            result = ask_one(client, base, product, int(environment), hours, question, ids)
            print(format_block(result), flush=True)
            results.append(result)
    print()
    print(format_table(results))
    return 0 if all(r.passed for r in results) else 1


if __name__ == "__main__":
    sys.exit(main())
