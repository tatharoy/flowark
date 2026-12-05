"""Gateway header values: plain text, or a secret reference (`env:NAME`, `file:/path`) read at call time.

A resolved value is never logged, never written to the trace and never cached; `redact` removes it from any error text.
"""

from __future__ import annotations

from ..secrets import SecretError, SecretResolver
from .base import ModelError

REFERENCE_SCHEMES = ("env:", "file:")


def is_reference(value: str) -> bool:
    return value.startswith(REFERENCE_SCHEMES)


def resolve_value(label: str, value: str, resolver: SecretResolver) -> str:
    try:
        return resolver(value)
    except SecretError as exc:  # the message names the reference, never a value
        raise ModelError(f"{label}: {exc}") from None


def resolve_headers(headers: dict[str, str], resolver: SecretResolver) -> tuple[dict[str, str], list[str]]:
    """The headers with every reference resolved, and the resolved secret values (for `redact`)."""
    out: dict[str, str] = {}
    secrets: list[str] = []
    for name, value in headers.items():
        if is_reference(value):
            out[name] = resolve_value(f"gateway header {name}", value, resolver)
            secrets.append(out[name])
        else:
            out[name] = value
    return out, secrets


def redact(text: str, secrets: list[str]) -> str:
    for secret in sorted({s for s in secrets if s}, key=len, reverse=True):
        text = text.replace(secret, "[redacted]")
    return text
