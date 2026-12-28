"""What a question asks for (docs/design/ai-assist-test-questions.md), decided in code after the focus step.

The orchestrator model may add an `intent` to its focus as a hint; code decides, the hint only breaks a tie when the words and the
scope say nothing. The intent picks the signals of the plan, the queries and how rows are judged:

* `identifier_outcome` an id was given: what happened to it (logs per system, then follow the correlation id);
* `system_issues` no id, one system ("is X healthy", "any issues in X", "show all errors for X"): errors-only logs + health;
* `workflow_issues` no id, one workflow ("did anything fail in Place Order"): the same for every application system of it;
* `problems` open problems of the scoped systems ("open problems", "alerts");
* `health_check` no id, and two or more of errors, response time and problems named: all of them, per system, plus dashboards;
* `performance` response times ("slow", "slowest", "latency", "response time"): spans summary, p95 against yesterday;
* `trace` a trace or its spans (also an id with a slowness word: where did the time go);
* `infra` one database, broker, storage or cache (health only);
* `vague` nothing to investigate named: one clarifying question.
"""

from __future__ import annotations

import re
from typing import Literal, get_args

Intent = Literal[
    "identifier_outcome",
    "health_check",
    "system_issues",
    "workflow_issues",
    "problems",
    "performance",
    "trace",
    "infra",
    "vague",
]
INTENTS: frozenset[str] = frozenset(get_args(Intent))
NO_IDENTIFIER_INTENTS: frozenset[str] = frozenset(
    {"system_issues", "workflow_issues"}
)  # errors-only log reads, no id
HINT_OK_WITHOUT_SCOPE: frozenset[str] = frozenset(
    {"problems", "performance"}
)  # intents that need no named system

_TRACE = re.compile(r"\b(?:traces?|spans?)\b", re.IGNORECASE)
_PERFORMANCE = re.compile(
    r"\b(?:slow(?:er|est|ly)?|latenc(?:y|ies)|response[\s-]*times?|p9[59]|sluggish)\b", re.IGNORECASE
)
_PROBLEMS = re.compile(
    r"\b(?:(?:open|recent|current|active|any)\s+problems?|problems|alerts?)\b", re.IGNORECASE
)
_ERRORS = re.compile(r"\b(?:errors?|exceptions?|failures?)\b", re.IGNORECASE)
# "latency problems" and "error alerts" name one kind, not two
_QUALIFIED_PROBLEMS = re.compile(
    r"\b(?:errors?|latency|performance|slowness|response[\s-]*times?)\s+(?:problems?|alerts?)\b",
    re.IGNORECASE,
)
_PROBLEM_WORD = re.compile(r"\b(?:problems?|alerts?)\b", re.IGNORECASE)
_RANKING = re.compile(
    r"\bslowest\b|\bwhich\s+(?:system|service)s?\s+(?:is|are)\s+(?:the\s+)?slow", re.IGNORECASE
)


def check_kinds(question: str) -> set[str]:
    """The kinds of check the question names: errors, response_time, problems."""
    bare = _QUALIFIED_PROBLEMS.sub(lambda m: m.group(0).rsplit(None, 1)[0], question)
    found = {("errors", _ERRORS), ("response_time", _PERFORMANCE), ("problems", _PROBLEM_WORD)}
    return {name for name, pattern in found if pattern.search(bare)}


def detect_intent(
    question: str,
    *,
    identifier: str | None,
    workflow_id: int | None,
    system_id: int | None,
    system_infra: bool = False,
    hint: str | None = None,
) -> Intent:
    """The intent of the question. `hint` is the model's own guess: used only when nothing else decides."""
    if _TRACE.search(question):
        return "trace"
    if not identifier and len(check_kinds(question)) >= 2:
        return "health_check"
    if _PERFORMANCE.search(question):
        return "trace" if identifier else "performance"
    if not identifier and _PROBLEMS.search(question):
        return "problems"
    if identifier:
        return "identifier_outcome"
    if system_id:
        return "infra" if system_infra else "system_issues"
    if workflow_id:
        return "workflow_issues"
    if hint in HINT_OK_WITHOUT_SCOPE:
        return hint  # type: ignore[return-value]
    return "vague"


def is_slowness(question: str) -> bool:
    """The question is about slowness or response time ("why was order X slow"): with an id, where did the time go."""
    return bool(_PERFORMANCE.search(question))


def is_ranking(question: str) -> bool:
    """ "Which system is slowest": the rows are ranked by p95, slowest first."""
    return bool(_RANKING.search(question))
