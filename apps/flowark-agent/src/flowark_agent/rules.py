"""Judges one system in code, from what the reads returned. No model, no tokens.

The tools already answer the question a subagent used to ask a model: a log line has a level, a status code, an error text; a
span is failed or not; a panel has its own verdict (computed in `reduce_signals`). The rules below turn that into the typed
finding: ok / failed / affected / unknown, a confidence, ONE short line for the row, and a few cleaned evidence lines that
start with what was read ("3 log lines, 1 error"). The detail lives in the incident summary, not in the row.

What counts as a failing log line (any of):
* the task's failure indicators (the connection's `logHints`), as case-insensitive text;
* a level of ERROR, FATAL, CRITICAL or SEVERE (a row field such as `loglevel`, or an uppercase level word in the text);
* an HTTP status of 400 to 599 (a row field such as `http.status_code`, or a phrase such as "answered 409" or "HTTP 503"),
  never a bare number such as "500 x product 3";
* an error word (error, exception, failed, timeout, refused, denied, rejected, cannot, unable) unless the line says it was
  fine ("no errors"), and unless the row's level is explicitly INFO, DEBUG or TRACE; a WARN line counts only with such a word.
"""

from __future__ import annotations

import re
from collections import Counter
from dataclasses import dataclass, field
from typing import Any

from .reduce import row_text
from .reduce_signals import SpanSummary

MAX_REASON = 120
MAX_SUMMARY = 110
MAX_EVIDENCE_LINES = 3

_LEVEL_KEYS = ("loglevel", "level", "severity", "log.level", "levelname", "log_level", "status")
_STATUS_KEYS = (
    "http.status_code",
    "http.response.status_code",
    "status_code",
    "statusCode",
    "response.status",
    "http_status",
    "http.status",
    "status",
)
_FAIL_LEVELS = {"ERROR", "ERR", "FATAL", "CRITICAL", "SEVERE", "EMERGENCY", "ALERT"}
_WARN_LEVELS = {"WARN", "WARNING"}
_QUIET_LEVELS = {"INFO", "DEBUG", "TRACE", "NOTICE", "LOG"}

_LEVEL_WORD = "TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|CRITICAL|SEVERE"
_STAMP = re.compile(
    r"^\s*\[?\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?\s*(?:Z|UTC|[+-]\d{2}:?\d{2})?\]?\s*"
)
_PID = re.compile(r"^\s*\[\d+\]\s*")
_CLOCK = re.compile(r"^\s*\d{2}:\d{2}:\d{2}(?:[.,]\d+)?\s*")
_SOURCE_BEFORE_LEVEL = re.compile(rf"^[\w.\-]+\s+(?=(?:{_LEVEL_WORD})\b)")
_LEVEL = re.compile(rf"^\[?(?:{_LEVEL_WORD})\]?[:\s\-]*")
_TOOL_PREFIX = re.compile(r"^(?:DETAIL|STATEMENT|LOG|HINT|CONTEXT):\s*")
_CORRELATION = re.compile(r"^(?:corr|correlationId|correlation_id)=\S+\s*")

_UPPER_LEVEL = re.compile(r"(?<![A-Za-z])(?:ERROR|FATAL|CRITICAL|SEVERE)(?![A-Za-z])")
_STATUS_PHRASE = re.compile(
    r"(?i)(?:\bstatus(?:\s*code)?|\bhttp(?:/\d(?:\.\d)?)?|\bcode|\banswered|\breturn(?:ed|s)?|\brespon(?:ded|se|ds)|\bgot)"
    r"\s*[:=]?\s*([45]\d\d)\b"
)
_ERROR_WORDS = re.compile(
    r"(?i)\b(?:errors?|exceptions?|fail(?:ed|s|ure|ures)?|fatal|time[sd]? ?out|refused|denied|rejected|cannot|can't|unable)\b"
)
_FINE = re.compile(r"(?i)\b(?:no|zero|0|without|not)\s+(?:errors?|exceptions?|failures?|fail(?:ed)?)\b")


def plural(n: int, one: str, many: str | None = None) -> str:
    return f"{n} {one if n == 1 else (many or one + 's')}"


def count_line(lines: int, errors: int) -> str:
    return f"{plural(lines, 'log line')}, {plural(errors, 'error')}"


def clean_line(text: str, limit: int = MAX_REASON) -> str:
    """A log line as one short readable line: timestamps, process ids, level words and tool noise removed, cut to `limit`."""
    cleaned = text.strip()
    for _ in range(8):
        before = cleaned
        for pattern in (_STAMP, _PID, _CLOCK, _SOURCE_BEFORE_LEVEL, _LEVEL, _TOOL_PREFIX, _CORRELATION):
            cleaned = pattern.sub("", cleaned, count=1)
        if cleaned == before:
            break
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned if len(cleaned) <= limit else cleaned[: limit - 1].rstrip() + "…"


def _field(row: dict[str, Any], keys: tuple[str, ...]) -> Any:
    for key in keys:
        if row.get(key) not in (None, ""):
            return row[key]
    return None


def _level(row: dict[str, Any]) -> str | None:
    value = _field(row, _LEVEL_KEYS)
    text = str(value).strip().upper() if isinstance(value, str) else ""
    return text if text in _FAIL_LEVELS | _WARN_LEVELS | _QUIET_LEVELS else None


def _status_code(row: dict[str, Any]) -> int | None:
    for key in _STATUS_KEYS:
        value = row.get(key)
        if isinstance(value, bool) or value in (None, ""):
            continue
        try:
            number = int(str(value).strip())
        except ValueError:
            continue
        return number
    return None


def is_failure(row: dict[str, Any], text: str, indicators: list[str]) -> bool:
    """True when the line is a failure by the rules in the module docstring. `text` is the cleaned line."""
    lowered = text.lower()
    if any(w.lower() in lowered for w in indicators if w):
        return True
    level = _level(row)
    if level in _FAIL_LEVELS:
        return True
    status = _status_code(row)
    if status is not None and 400 <= status < 600:
        return True
    if _STATUS_PHRASE.search(text):
        return True
    if level in _QUIET_LEVELS:
        return False
    if level is None and _UPPER_LEVEL.search(text):
        return True
    return bool(_ERROR_WORDS.search(_FINE.sub("", text)))


# a success status in the text: "-> 201", "HTTP 200", "status=200", '"status":200', "answered 200"
_SUCCESS_PHRASE = re.compile(
    r"(?i)(?:->|\bstatus(?:[\s_]*code)?|\bhttp(?:/\d(?:\.\d)?)?|\bcode|\banswered|\breturn(?:ed|s)?|\brespon(?:ded|se|ds)|\bgot)"
    r"[\"']?\s*[:=]?\s*[\"']?([123]\d\d)\b"
)


def has_success_status(row: dict[str, Any], text: str, codes: list[int]) -> bool:
    """True when the line carries a status code the workflow connections define as success (`successCodes`)."""
    if not codes:
        return False
    status = _status_code(row)
    if status is not None and status in codes:
        return True
    return any(int(m.group(1)) in codes for m in _SUCCESS_PHRASE.finditer(text))


@dataclass(frozen=True)
class Verdict:
    status: str
    confidence: str
    summary: str
    reason: str | None = None
    evidence: list[str] = field(default_factory=list)


def _one_line(text: str, limit: int = MAX_SUMMARY) -> str:
    text = re.sub(r"\s+", " ", text).strip()
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "…"


def _prefixed(system: str, text: str) -> str:
    return text if text.lower().startswith(system.lower()) else f"{system}: {text}"


# --- logs --------------------------------------------------------------------------------------------------------


def judge_logs(
    system: str,
    rows: list[dict[str, Any]],
    total: int,
    failure_words: list[str],
    success_words: list[str],
    success_codes: list[int] | None = None,
) -> Verdict:
    lines = [
        (r, row_text(r)) for r in rows
    ]  # the raw line decides (levels and codes are in it); the cleaned one is shown
    n = max(total, len(rows))
    failing = [(r, t) for r, t in lines if is_failure(r, t, failure_words)]
    head = count_line(n, len(failing))
    if not rows:
        return Verdict("unknown", "unknown", "No log lines found.", evidence=[head])
    if failing:
        reason = clean_line(failing[0][1], MAX_REASON)
        shown = [clean_line(t, MAX_REASON) for _, t in failing[:MAX_EVIDENCE_LINES]]
        return Verdict("failed", "confirmed", _one_line(_prefixed(system, reason)), reason, [head, *shown])
    good = next((t for _, t in lines if any(w.lower() in t.lower() for w in success_words if w)), None)
    shown = [clean_line(t, MAX_REASON) for _, t in lines[:MAX_EVIDENCE_LINES]]
    plain = _one_line(f"{system}: {plural(n, 'log line')}, no errors.")
    if good is not None:
        summary = _one_line(f"{system}: {clean_line(good, MAX_REASON)}")
        return Verdict("ok", "confirmed", summary, None, [head, *shown])
    codes = list(success_codes or [])
    if any(
        has_success_status(r, t, codes) for r, t in lines
    ):  # a success status the connection defines: explicit evidence
        return Verdict("ok", "confirmed", plain, None, [head, *shown])
    return Verdict("ok", "inferred", plain, None, [head, *shown])


# --- logs without an identifier: the errors of a window ----------------------------------------------------------

_VARIABLE = re.compile(r"\S*\d\S*")


def normalise_message(text: str) -> str:
    """A log line as a message pattern: the cleaned line with every token that holds a digit (ids, numbers, times) as `#`."""
    line = _VARIABLE.sub("#", clean_line(text, 300))
    return re.sub(r"(?:#\W*){2,}", "# ", line).strip() or "(empty message)"


def judge_error_logs(system: str, rows: list[dict[str, Any]], total: int) -> Verdict:
    """The rows are what an errors-only query returned: every one is an error line. They are grouped by message with the digits
    and ids stripped; the row says how many and the most frequent message. None: ok, Inferred (absence is not proof)."""
    if not rows:
        return Verdict("ok", "inferred", "No error lines in the window.", None, ["0 error lines"])
    n = max(total, len(rows))
    groups = Counter(normalise_message(row_text(r)) for r in rows)
    order = list(groups)
    ranked = sorted(groups.items(), key=lambda kv: (-kv[1], order.index(kv[0])))
    top, count = ranked[0]
    summary = _one_line(f"{plural(n, 'error line')}; most frequent: {top} ({count})")
    evidence = [plural(n, "error line"), *[f"{k} x {m}" for m, k in ranked[:MAX_EVIDENCE_LINES]]]
    return Verdict("failed", "confirmed", summary, summary, evidence)


def _alnum(text: str) -> str:
    return re.sub(r"[^a-z0-9]", "", text.lower())


def _same_system(service: str, system: str) -> bool:
    a, b = _alnum(service), _alnum(system)
    return bool(a and b and (a == b or a in b or b in a))


# --- traces ------------------------------------------------------------------------------------------------------


def judge_trace(system: str, spans: SpanSummary) -> Verdict:
    head = f"{spans.spans} spans, {spans.failed} failed"
    if spans.spans == 0:
        return Verdict("unknown", "unknown", "No spans found for this trace.", evidence=[head])
    if not spans.failed_spans:
        return Verdict(
            "ok", "confirmed", f"{spans.spans} spans, none failed", evidence=[head, *spans.lines[:3]]
        )
    mine = [s for s in spans.failed_spans if _same_system(s[0], system)]
    service, name = (mine or spans.failed_spans)[0]
    in_trace = any(_same_system(s, system) for s in spans.services)
    status = "failed" if mine or not in_trace else "affected"
    detail = [
        ln for ln in spans.lines if ln.startswith(("failed span", "the request stopped"))
    ] or spans.lines
    return Verdict(
        status,
        "confirmed",
        _one_line(f"Span {name} failed in {service}"),
        f"Span {name} failed in {service}",
        [head, *detail[:MAX_EVIDENCE_LINES]],
    )


def flow_line(
    spans: SpanSummary, system_names: list[str], problem_systems: list[str], limit: int = 400
) -> str | None:
    """How the request moved, from its trace, in one line: the systems in the order they were first seen and where a span
    failed. "Trace: Order Gateway → Product API → Fulfillment Worker. Span failed in Product API: POST /reserve."
    A trace with no failed span says so and, when the logs show a failing system, that the error is in its logs."""
    if spans.spans == 0 or not spans.order:
        return None

    def shown(
        service: str,
    ) -> (
        str
    ):  # a service no system is named after is shown readable: notification-service -> Notification Service
        return next(
            (n for n in system_names if _same_system(service, n)), re.sub(r"[-_]+", " ", service).title()
        )

    path = " → ".join(dict.fromkeys(shown(s) for s in spans.order))
    if spans.failed_spans:
        service, name = spans.failed_spans[0]
        tail = f"Span failed in {shown(service)}: {name}."
    else:
        tail = "No span failed."
        if problem_systems:
            tail += f" The error is in the logs of {', '.join(problem_systems)}."
    line = f"Trace: {path}. {tail}"
    return line if len(line) <= limit else line[: limit - 1].rstrip() + "…"


def slowest_span_of(system: str, spans: SpanSummary) -> tuple[str, float] | None:
    """The slowest span of the system's service in the trace: (name, milliseconds). Durations of the spans templates are nanoseconds."""
    for service, (name, duration) in spans.slowest.items():
        if _same_system(service, system):
            return name, duration / 1_000_000.0
    return None


def judge_trace_timing(system: str, spans: SpanSummary) -> Verdict:
    """A slowness question about one id: failed spans decide as in any trace; else the system's slowest span and its duration, in one
    line ("Product API: slowest span POST /reserve 840 ms"). The duration is a measurement, not a verdict: no threshold judges it."""
    if spans.failed_spans:
        return judge_trace(system, spans)
    head = f"{spans.spans} spans, {spans.failed} failed"
    slowest = slowest_span_of(system, spans)
    if slowest is None:
        return Verdict(
            "ok", "inferred", _one_line(f"{system}: no span with a duration in this trace"), evidence=[head]
        )
    name, ms = slowest
    return Verdict(
        "ok",
        "inferred",
        _one_line(f"{system}: slowest span {name} {ms:,.0f} ms"),
        evidence=[head, f"slowest span: {name} {ms:,.0f} ms", *spans.lines[:2]],
    )


# --- health ------------------------------------------------------------------------------------------------------


def _num(value: float | None) -> str:
    if value is None:
        return "n/a"
    return str(int(value)) if float(value).is_integer() else f"{value:.2f}".rstrip("0").rstrip(".")


def _panel_line(f: dict[str, Any]) -> str:
    source = {
        "panel_threshold": f"threshold {_num(f.get('threshold'))}",
        "baseline": f"a day earlier {_num(f.get('baseline'))}",
        "problem": "open problem",
    }.get(str(f.get("verdictSource")), "")
    return (
        f"{f['panel']} is {_num(f.get('value'))}"
        + (f" ({source})" if source else "")
        + f", {f.get('trend', 'flat')}"
    )


def judge_health(
    system: str,
    service: str,
    problem_count: int,
    open_total: int,
    health_rows: list[dict[str, Any]],
    facts: list[dict[str, Any]],
    *,
    problems_read: bool = False,
) -> Verdict:
    """Health from what the tool itself says, never from a threshold of ours: a red panel (its own threshold, an open problem
    or yesterday's value, in that order of trust), open problems on the service, else `ok` only when the tool was asked for
    problems and has none (Inferred: no problem is not proof) or every panel is within its own threshold."""
    head = f"{plural(len(facts), 'panel')}, {plural(problem_count, 'open problem')}"
    evidence = [head]
    for r in health_rows[:2]:
        if "requests" in r and "failed" in r:
            evidence.append(
                f"{service}: {_num(float(r['failed']))} failed of {_num(float(r['requests']))} requests"
            )
        else:
            evidence.append(clean_line(row_text(r), MAX_REASON))
    evidence += [f"{f['dashboard']} / {_panel_line(f)}" for f in facts]
    evidence = evidence[: 1 + MAX_EVIDENCE_LINES + 1]
    red = [f for f in facts if f.get("verdict") == "red"]
    if red:  # the panel's own numbers say more than the fact that a problem is open
        confidence = "confirmed" if all(f.get("confidence") == "confirmed" for f in red) else "inferred"
        return Verdict(
            "affected",
            confidence,
            _one_line(f"{red[0]['dashboard']}: {_panel_line(red[0])}"),
            evidence=evidence,
        )
    if problem_count:
        summary = f"{system}: {plural(problem_count, 'open problem')} on {service}"
        return Verdict("affected", "confirmed", _one_line(summary), evidence=evidence)
    judged = [f for f in facts if f.get("verdict") == "ok"]
    if judged and len(judged) == len(facts):
        confidence = "confirmed" if all(f.get("confidence") == "confirmed" for f in judged) else "inferred"
        return Verdict(
            "ok",
            confidence,
            _one_line(f"{system}: {plural(len(judged), 'panel')} look normal."),
            evidence=evidence,
        )
    if problems_read:
        return Verdict(
            "ok", "inferred", _one_line(f"{system}: no open problems on {service}."), evidence=evidence
        )
    if facts:
        return Verdict(
            "unknown",
            "unknown",
            _one_line(f"{system}: {plural(len(facts), 'panel')} read, no threshold or problem to judge by."),
            evidence=evidence,
        )
    return Verdict(
        "unknown",
        "unknown",
        _one_line(f"{system}: no threshold or open problem to judge by."),
        evidence=evidence,
    )


# --- open problems -----------------------------------------------------------------------------------------------

_TITLE_KEYS = ("event.name", "title", "name", "display_name", "displayName", "display_id")


def problem_title(row: dict[str, Any]) -> str:
    for key in _TITLE_KEYS:
        if row.get(key) not in (None, ""):
            return clean_line(str(row[key]), MAX_REASON)
    return clean_line(row_text(row), MAX_REASON)


def judge_problems(rows: list[dict[str, Any]]) -> Verdict:
    """Open problems of one system, from `list_problems`: the count and the first title. None: ok, Inferred."""
    if not rows:
        return Verdict("ok", "inferred", "No open problems.", None, ["0 open problems"])
    title = problem_title(rows[0])
    head = plural(len(rows), "open problem")
    evidence = [head, *[problem_title(r) for r in rows[:MAX_EVIDENCE_LINES]]]
    line = _one_line(f"{head}, first: {title}")
    return Verdict("affected", "confirmed", line, line, evidence)


# --- performance -------------------------------------------------------------------------------------------------

SLOW_FACTOR = 2.0  # p95 at least this many times the baseline's ...
SLOW_MIN_DIFF_MS = 100.0  # ... and at least this much slower in absolute terms
MIN_REQUESTS = 5  # fewer real requests than this and the percentile is not judged
PROBE_NOTE = "health checks excluded"  # the service_health template leaves probe spans out of every count and percentile


@dataclass(frozen=True)
class PerfRead:
    """What a spans summary said about one service: counts and percentiles in milliseconds (health checks excluded), and p95 of the
    baseline window (a day or a week earlier)."""

    requests: int
    failed: int
    p50_ms: float | None
    p95_ms: float | None
    baseline_p95_ms: float | None = None
    baseline_label: str = "yesterday"


def _ms(value: float | None) -> str:
    return "n/a" if value is None else f"{value:,.0f} ms"


def judge_performance(system: str, perf: PerfRead | None) -> Verdict:
    """Response time from the spans summary: failures first (affected), then too few requests (not judged), then p95 at least twice the
    baseline's and 100 ms worse (affected, Inferred: the baseline is a comparison, not a threshold), else ok (Inferred)."""
    if perf is None or perf.requests == 0:
        return Verdict(
            "unknown", "unknown", _one_line(f"{system}: no requests in the window."), evidence=["0 requests"]
        )
    evidence = [
        f"{plural(perf.requests, 'request')}, {perf.failed} failed",
        f"p50 {_ms(perf.p50_ms)}, p95 {_ms(perf.p95_ms)}",
    ]
    if perf.baseline_p95_ms is not None:
        evidence.append(f"{perf.baseline_label} p95 {_ms(perf.baseline_p95_ms)}")
    if perf.failed > 0:
        line = f"{perf.failed:,} failed of {perf.requests:,} requests, p95 {_ms(perf.p95_ms)} ({PROBE_NOTE})"
        return Verdict("affected", "confirmed", _one_line(f"{system}: {line}"), evidence=evidence)
    if perf.requests < MIN_REQUESTS:
        line = f"Only {perf.requests} requests in the window; p95 not judged"
        return Verdict("ok", "inferred", _one_line(f"{system}: {line}"), evidence=evidence)
    p95, base = perf.p95_ms, perf.baseline_p95_ms
    if p95 is not None and base is not None and p95 >= SLOW_FACTOR * base and p95 - base >= SLOW_MIN_DIFF_MS:
        line = (
            f"p95 {_ms(p95)} ({perf.baseline_label} {_ms(base)}) of {perf.requests:,} requests ({PROBE_NOTE})"
        )
        return Verdict("affected", "inferred", _one_line(f"{system}: {line}"), evidence=evidence)
    line = f"p95 {_ms(p95)} of {perf.requests:,} requests ({PROBE_NOTE})"
    return Verdict("ok", "inferred", _one_line(f"{system}: {line}"), evidence=evidence)


# --- external systems named in a caller's logs -------------------------------------------------------------------


def _name_variants(name: str) -> list[str]:
    lowered = name.lower().strip()
    return [
        v
        for v in {lowered, lowered.replace(" ", "-"), lowered.replace(" ", "_"), lowered.replace(" ", "")}
        if v
    ]


def external_calls(
    rows: list[dict[str, Any]], externals: list[dict[str, Any]], failure_words: list[str]
) -> list[dict[str, Any]]:
    """How each external system's call looked from the caller's logs: the first failing line that names it (failed), else the
    first line that names it (ok). A system the logs never name gives nothing: we do not guess."""
    found: list[dict[str, Any]] = []
    for external in externals:
        variants = _name_variants(str(external["name"]))
        mentions = [(r, row_text(r)) for r in rows if any(v in row_text(r).lower() for v in variants)]
        if not mentions:
            continue
        failing = [(r, t) for r, t in mentions if is_failure(r, t, failure_words)]
        chosen = failing[0] if failing else mentions[0]
        reason = clean_line(chosen[1], MAX_REASON)
        found.append(
            {
                "systemId": external["id"],
                "status": "failed" if failing else "ok",
                "reason": reason,
                "evidence": [reason],
            }
        )
    return found
