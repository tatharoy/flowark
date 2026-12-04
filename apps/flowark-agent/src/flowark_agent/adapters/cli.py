"""Runs a vendor's official CLI as a subprocess: no shell, a fixed argument list, a time limit and a size cap.

The query text goes in on stdin, never into a shell line, so quoting never changes what is run and the text is not visible
in the process list. The environment is passed in explicitly (credentials live there, nowhere else).
"""

from __future__ import annotations

import asyncio
import contextlib
import os
import signal
import sys
from dataclasses import dataclass
from typing import Any, Protocol

from ..trace import CURRENT as TRACE_SPAN

MAX_OUTPUT_BYTES = 2_000_000


@dataclass(frozen=True)
class CliResult:
    returncode: int
    stdout: str
    stderr: str
    timed_out: bool = False
    truncated: bool = False


class CliRunner(Protocol):
    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult: ...


async def _kill_tree(process: asyncio.subprocess.Process) -> None:
    """Stops the process and anything it started, so no vendor CLI helper keeps running or holds the pipes open."""
    if process.returncode is None:
        try:
            if sys.platform == "win32":
                killer = await asyncio.create_subprocess_exec(
                    "taskkill",
                    "/F",
                    "/T",
                    "/PID",
                    str(process.pid),
                    stdout=asyncio.subprocess.DEVNULL,
                    stderr=asyncio.subprocess.DEVNULL,
                )
                await killer.wait()
            else:
                os.killpg(
                    process.pid, signal.SIGKILL
                )  # started in its own session, so the group is the process tree
        except (ProcessLookupError, PermissionError, OSError):
            pass
        with contextlib.suppress(ProcessLookupError):
            process.kill()
    with contextlib.suppress(TimeoutError):  # never wait forever for a process that was just killed
        await asyncio.wait_for(process.wait(), timeout=5)


class SubprocessCliRunner:
    """The real runner. Only the variables in `env` plus a minimal base reach the process. A run that exceeds its time limit
    is killed with everything it started."""

    _BASE_ENV = ("PATH", "SYSTEMROOT", "HOME", "USERPROFILE", "TMPDIR", "TEMP", "TMP", "LANG")

    async def run(
        self, argv: list[str], *, env: dict[str, str], stdin: str | None, timeout: float
    ) -> CliResult:
        span = TRACE_SPAN.get()
        attempt = span if span is not None and span.get("kind") == "attempt" else None
        if attempt is not None and attempt.get("_rec") is not None:
            attempt["command"] = attempt["_rec"].command(argv)  # masked; secrets are in `env`, never in argv
        base = {k: os.environ[k] for k in self._BASE_ENV if k in os.environ}
        extra: dict[str, Any] = {} if sys.platform == "win32" else {"start_new_session": True}
        process = await asyncio.create_subprocess_exec(
            *argv,
            stdin=asyncio.subprocess.PIPE if stdin is not None else asyncio.subprocess.DEVNULL,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            env={**base, **env},
            **extra,
        )
        talk = asyncio.ensure_future(
            process.communicate(stdin.encode("utf-8") if stdin is not None else None)
        )
        done, _ = await asyncio.wait({talk}, timeout=timeout)
        if not done:
            await _kill_tree(process)
            talk.cancel()
            await asyncio.wait({talk}, timeout=2)
            if attempt is not None:
                attempt["error"] = f"the command did not finish in {timeout:g} s and was stopped"
            return CliResult(-1, "", "", timed_out=True)
        out, err = talk.result()
        if attempt is not None:
            attempt["exitCode"] = process.returncode
        truncated = len(out) > MAX_OUTPUT_BYTES
        return CliResult(
            process.returncode if process.returncode is not None else -1,
            out[:MAX_OUTPUT_BYTES].decode("utf-8", errors="replace"),
            err[:MAX_OUTPUT_BYTES].decode("utf-8", errors="replace"),
            truncated=truncated,
        )
