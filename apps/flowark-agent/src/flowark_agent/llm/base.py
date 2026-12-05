"""ChatModel protocol, a deterministic FakeModel for tests and evals, and cost calculation."""

from __future__ import annotations

from collections import defaultdict, deque
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol

from ..config import Price


class ModelError(Exception):
    """The model call failed (provider down, key missing, timeout)."""


@dataclass(frozen=True)
class ModelReply:
    text: str
    tokens_in: int
    tokens_out: int
    cost: float | None = None  # the gateway's own cost when it reports one


class ChatModel(Protocol):
    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        """One model call. `purpose` names the step (`focus`, `plan`, `answer`, `log:<systemId>`...)."""
        ...


class NoModel:
    """Used when no usable model is configured: every call fails with the reason, so the run falls back to links."""

    def __init__(self, message: str = "no model is configured (agent.llm.key-ref)") -> None:
        self.message = message

    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        raise ModelError(self.message)


def cost_for(reply: ModelReply, model: str, pricing: dict[str, Price]) -> tuple[float, str]:
    """Cost of a reply and its source: the gateway's figure when given, else the price list."""
    if reply.cost is not None:
        return reply.cost, "gateway"
    price = pricing.get(model)
    if price is None:
        return 0.0, "price_list"
    return (reply.tokens_in * price.input + reply.tokens_out * price.output) / 1_000_000, "price_list"


Script = str | tuple[str, int, int] | ModelReply | Callable[[str], ModelReply | str]


class FakeModel:
    """Scripted replies per purpose. A key matches the full purpose first (`log:2`), then the part before `:`.

    Each key holds a queue; the last entry repeats once the queue is down to it, unless `strict` is set.
    A reply is a string (tokens estimated from its length), `(text, in, out)`, a `ModelReply` or a callable
    that gets the user message.
    """

    def __init__(self, script: dict[str, list[Script]] | None = None, *, strict: bool = False) -> None:
        self._queues: dict[str, deque[Script]] = defaultdict(deque)
        for key, replies in (script or {}).items():
            self._queues[key].extend(replies)
        self._strict = strict
        self.calls: list[tuple[str, str, str, str]] = []  # (model, purpose, system, user)

    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        self.calls.append((model, purpose, system, user))
        key = purpose if purpose in self._queues else purpose.split(":")[0]
        queue = self._queues.get(key)
        if not queue:
            raise ModelError(f"no scripted reply for {purpose!r}")
        item = queue[0] if len(queue) == 1 and not self._strict else queue.popleft()
        if callable(item):
            item = item(user)
        if isinstance(item, ModelReply):
            return item
        if isinstance(item, tuple):
            return ModelReply(item[0], item[1], item[2])
        return ModelReply(item, max(1, len(system + user) // 4), max(1, len(item) // 4))
