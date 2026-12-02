"""Secret references: Flowark keeps only a reference into the organization's secret store, never the secret.

A reference is read at call time and handed to a subprocess environment or an MCP session. Nothing is cached on disk and
the value never goes to a log. Supported schemes: `env:NAME` (an environment variable) and `file:/path` (a file mounted by
the platform, for example a Kubernetes secret volume). Vault, AWS Secrets Manager, Azure Key Vault and the others are added
as further schemes behind the same `SecretResolver`.
"""

from __future__ import annotations

import os
from collections.abc import Callable
from pathlib import Path

SecretResolver = Callable[[str], str]


class SecretError(Exception):
    """A reference that cannot be resolved. The message never contains a secret value."""


def resolve_secret(ref: str) -> str:
    scheme, _, rest = ref.partition(":")
    if scheme == "env" and rest:
        value = os.environ.get(rest)
        if not value:
            raise SecretError(f"secret reference {ref} is not set")
        return value
    if scheme == "file" and rest:
        path = Path(rest)
        try:
            value = path.read_text(encoding="utf-8").strip()
        except OSError as exc:
            raise SecretError(f"secret reference {ref} cannot be read") from exc
        if not value:
            raise SecretError(f"secret reference {ref} is empty")
        return value
    raise SecretError(f"secret reference {ref!r} uses a scheme that is not supported yet (env: and file:)")
