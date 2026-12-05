"""Shared base of the LangChain-backed model clients: build the chat object, call it, read text and usage.

A client only says how to build the constructor arguments (`_kwargs`) and how to make the real chat object (`_default_chat`,
imported lazily so tests and CI never need a provider library or a key). Tests pass a fake `chat_factory`.
"""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

from ..config import Llm
from ..secrets import SecretResolver, resolve_secret
from .base import ModelError, ModelReply
from .headers import redact, resolve_headers, resolve_value

ChatFactory = Callable[[dict[str, Any]], Any]
MAX_TOKENS = 4096


class ChatClient:
    extra = ""  # the pip extra that installs the provider library

    def __init__(
        self,
        llm: Llm,
        *,
        gateway: bool = False,
        resolver: SecretResolver = resolve_secret,
        chat_factory: ChatFactory | None = None,
    ) -> None:
        self._llm = llm
        self._gateway = gateway
        self._resolver = resolver
        self._chat_factory = chat_factory or self._default_chat

    def _default_chat(self, kwargs: dict[str, Any]) -> Any:  # pragma: no cover - needs the provider library
        raise NotImplementedError

    def _kwargs(self, model: str, secrets: list[str]) -> dict[str, Any]:
        raise NotImplementedError

    def _key(self, secrets: list[str]) -> str | None:
        ref = self._llm.key_ref
        if not ref:
            return None
        value = resolve_value("agent.llm.key-ref", ref, self._resolver)
        secrets.append(value)
        return value

    def _gateway_headers(self, secrets: list[str]) -> dict[str, str]:
        headers, found = resolve_headers(self._llm.gateway.headers, self._resolver)
        secrets.extend(found)
        return headers

    async def complete(self, *, model: str, purpose: str, system: str, user: str) -> ModelReply:
        secrets: list[str] = []
        kwargs = self._kwargs(model, secrets)  # references are resolved here, at call time
        try:
            chat = self._chat_factory(kwargs)
        except ImportError as exc:
            raise ModelError(f"install the {self.extra} extra: uv sync --extra {self.extra}") from exc
        try:
            message = await chat.ainvoke([("system", system), ("human", user)])
        except Exception as exc:
            raise ModelError(redact(str(exc), secrets)) from None
        return read_reply(message)


def read_reply(message: Any) -> ModelReply:
    usage = getattr(message, "usage_metadata", None) or {}
    content = message.content
    text = (
        content
        if isinstance(content, str)
        else "".join(part.get("text", "") if isinstance(part, dict) else str(part) for part in content)
    )
    return ModelReply(text, int(usage.get("input_tokens", 0)), int(usage.get("output_tokens", 0)))


def gateway_auth(
    llm: Llm, style: str, key: str | None, native_header: str, native_prefix: str
) -> tuple[str, dict[str, str]]:
    """The api key for the SDK and the extra header that carries it when the gateway wants another one.

    The SDK sends the key as `native_header` with `native_prefix`; when the gateway names a different header or prefix the
    key also goes out in that header. No key (the credential is in `headers`): a placeholder, as the SDKs require one."""
    if key is None:
        return "none", {}
    name = llm.gateway.auth_header or native_header
    default_prefix = "Bearer " if name.lower() == "authorization" else ""
    prefix = llm.gateway.auth_prefix if llm.gateway.auth_prefix is not None else default_prefix
    if name.lower() == native_header.lower() and prefix == native_prefix:
        return key, {}
    return key, {name: prefix + key}
