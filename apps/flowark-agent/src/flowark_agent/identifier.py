"""What kind of identifier a question names (docs/design/ai-agents.md section 4c).

Two kinds, because Flowark's dialects search different fields for them:

* **object id**: the primary key of a business resource (an order, payment, customer, client, shipment). The default: most
  questions name one ("what happened to order ORD-F58611?").
* **correlation id**: an id that follows one request through the systems (a correlation, request or trace id).

Decided in code, in this order: words in the question ("correlation id", "request id", "trace id" ... or "order id",
"object id" ...), then a decisive shape (a UUID, a 32-character trace id, a `gen-`, `ui-`, `corr-`, `req-`, `trace-` prefix or an
`-order`/`-refund` suffix are correlation ids; an uppercase prefix such as `ORD-` or `PAY-` is a resource id), then the model's
choice from the focus step, then the default.
"""

from __future__ import annotations

import re
from typing import Literal

Role = Literal["correlation_id", "object_id"]

_CORRELATION_WORDS = re.compile(
    r"\b(correlation[\s_-]*ids?|request[\s_-]*ids?|trace[\s_-]*ids?|x-correlation-id|x-request-id)\b",
    re.IGNORECASE,
)
_OBJECT_WORDS = re.compile(
    r"\b(object[\s_-]*ids?|primary[\s_-]*keys?|(order|payment|customer|client|shipment|invoice|account|transaction)[\s_-]*ids?)\b",
    re.IGNORECASE,
)
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", re.IGNORECASE)
_TRACE_HEX = re.compile(r"^[0-9a-f]{32}$", re.IGNORECASE)
_CORRELATION_PREFIX = re.compile(r"^(gen|ui|corr|cid|req|trace|txn-trace|x)[-_]", re.IGNORECASE)
_CORRELATION_SUFFIX = re.compile(r"[-_](order|refund|browse|request|call)$", re.IGNORECASE)
_RESOURCE_SHAPE = re.compile(r"^[A-Z]{2,6}[-_][A-Z0-9][A-Z0-9_-]*$")


def other_role(role: Role) -> Role:
    return "correlation_id" if role == "object_id" else "object_id"


def _by_words(question: str, identifier: str) -> Role | None:
    """A word right before the identifier is the strongest sign; otherwise any such word in the question."""
    before = question.split(identifier, 1)[0][-40:]
    for text in (before, question):
        correlation = _CORRELATION_WORDS.search(text)
        obj = _OBJECT_WORDS.search(text)
        if correlation and not obj:
            return "correlation_id"
        if obj and not correlation:
            return "object_id"
        if correlation and obj:
            return "correlation_id" if correlation.start() > obj.start() else "object_id"
    return None


def _by_shape(identifier: str) -> Role | None:
    if _UUID.match(identifier) or _TRACE_HEX.match(identifier):
        return "correlation_id"
    if _CORRELATION_PREFIX.match(identifier) or _CORRELATION_SUFFIX.search(identifier):
        return "correlation_id"
    if _RESOURCE_SHAPE.match(identifier):
        return "object_id"
    return None


def classify_identifier(question: str, identifier: str | None, model_role: str | None = None) -> Role:
    """The kind of identifier the question names; an object id unless something says otherwise."""
    if not identifier:
        return "object_id"
    role = _by_words(question, identifier) or _by_shape(identifier)
    if role:
        return role
    if model_role in ("correlation_id", "object_id"):
        return model_role  # type: ignore[return-value]
    return "object_id"
