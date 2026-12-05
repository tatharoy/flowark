"""Anthropic provider through `langchain-anthropic`, direct or through an Anthropic-style company gateway.

The library is imported only when a run really needs a real model, so tests and CI never import it and never need a key.
The key and any gateway header are secret references read at call time (`agent.llm.key-ref`, `agent.llm.gateway.headers`).
"""

from __future__ import annotations

from typing import Any

from .chat import MAX_TOKENS, ChatClient, gateway_auth


class AnthropicModel(ChatClient):
    extra = "anthropic"

    def _default_chat(self, kwargs: dict[str, Any]) -> Any:  # pragma: no cover - needs the provider library
        from langchain_anthropic import ChatAnthropic  # noqa: PLC0415 - lazy on purpose

        return ChatAnthropic(**kwargs)

    def _kwargs(self, model: str, secrets: list[str]) -> dict[str, Any]:
        key = self._key(secrets)
        kwargs: dict[str, Any] = {"model": model, "max_tokens": MAX_TOKENS}
        if not self._gateway:
            kwargs["api_key"] = key
            return kwargs
        kwargs["api_key"], extra = gateway_auth(self._llm, "anthropic", key, "x-api-key", "")
        kwargs["base_url"] = self._llm.gateway.url
        headers = {**extra, **self._gateway_headers(secrets)}
        if headers:
            kwargs["default_headers"] = headers
        return kwargs
