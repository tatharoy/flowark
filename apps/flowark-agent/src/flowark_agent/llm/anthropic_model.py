"""Anthropic provider through `langchain-anthropic`.

Imported only when a run really needs a real model, so tests and CI never import it and never need a key.
The key is read from the secret store by reference at call time (`agent.llm.key-ref`). `SecretResolver` is the
seam: M1 resolves `env:NAME` references from the environment only.
"""

from __future__ import annotations

import os
from collections.abc import Callable
from typing import Any

from ..config import Llm
from .base import ModelError, ModelReply

SecretResolver = Callable[[str], str]


def resolve_env_ref(ref: str) -> str:
    if not ref.startswith("env:"):
        raise ModelError("only env: references are resolved in M1; add a secret-store resolver")
    value = os.environ.get(ref[4:])
    if not value:
        raise ModelError(f"secret reference {ref} is not set")
    return value


class AnthropicModel:
    def __init__(self, llm: Llm, resolver: SecretResolver = resolve_env_ref) -> None:
        if not llm.key_ref:
            raise ModelError("agent.llm.key-ref is not configured")
        self._llm = llm
        self._resolver = resolver

    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        try:
            from langchain_anthropic import ChatAnthropic  # noqa: PLC0415 - lazy on purpose
        except ImportError as exc:
            raise ModelError("install the anthropic extra: uv sync --extra anthropic") from exc
        kwargs: dict[str, Any] = {
            "model": model,
            "api_key": self._resolver(self._llm.key_ref or ""),
            "max_tokens": 4096,
        }
        if self._llm.route == "gateway" and self._llm.gateway.url:
            kwargs["base_url"] = self._llm.gateway.url
            kwargs["default_headers"] = self._llm.gateway.headers
        chat = ChatAnthropic(**kwargs)
        try:
            message = await chat.ainvoke([("system", system), ("human", user)])
        except Exception as exc:
            raise ModelError(str(exc)) from exc
        usage = getattr(message, "usage_metadata", None) or {}
        content = message.content
        text = (
            content
            if isinstance(content, str)
            else "".join(part.get("text", "") if isinstance(part, dict) else str(part) for part in content)
        )
        return ModelReply(text, int(usage.get("input_tokens", 0)), int(usage.get("output_tokens", 0)))
