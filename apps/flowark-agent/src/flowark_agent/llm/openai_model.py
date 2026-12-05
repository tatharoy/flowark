"""OpenAI provider through `langchain-openai`, direct or through an OpenAI-style company gateway.

Lazy import like the Anthropic client. Organization and project go out as the `OpenAI-Organization` and `OpenAI-Project` headers.
"""

from __future__ import annotations

from typing import Any

from .chat import MAX_TOKENS, ChatClient, gateway_auth


class OpenAIModel(ChatClient):
    extra = "openai"

    def _default_chat(self, kwargs: dict[str, Any]) -> Any:  # pragma: no cover - needs the provider library
        from langchain_openai import ChatOpenAI  # noqa: PLC0415 - lazy on purpose

        return ChatOpenAI(**kwargs)

    def _kwargs(self, model: str, secrets: list[str]) -> dict[str, Any]:
        key = self._key(secrets)
        kwargs: dict[str, Any] = {"model": model, "max_tokens": MAX_TOKENS}
        headers: dict[str, str] = {}
        if self._gateway:
            kwargs["api_key"], headers = gateway_auth(self._llm, "openai", key, "Authorization", "Bearer ")
            kwargs["base_url"] = self._llm.gateway.url
            headers = {**headers, **self._gateway_headers(secrets)}
        else:
            kwargs["api_key"] = key
        if self._llm.openai.organization:
            headers.setdefault("OpenAI-Organization", self._llm.openai.organization)
        if self._llm.openai.project:
            headers.setdefault("OpenAI-Project", self._llm.openai.project)
        if headers:
            kwargs["default_headers"] = headers
        return kwargs
