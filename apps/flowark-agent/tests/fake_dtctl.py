"""A stand-in for `dtctl`, used as the Dynatrace adapter's `binary` in the integration tests.

It speaks the part of dtctl the adapter uses:

  dtctl query -f - -A -o json -M --default-timeframe-start S --default-timeframe-end E   (the DQL arrives on stdin)
  dtctl get dashboard <id> -A -o json

and answers from a scenario file (the path is in FAKE_DTCTL_SCENARIO, set by the launcher the test writes):

  {"calls": "<folder the fake writes one json file per call into>", "state": "<counter file>",
   "routes": [{"match": "text found in stdin or argv", "response": SPEC or [SPEC, ...]}], "default": SPEC}

SPEC is one of {"records": [...], "context": {...}}  (dtctl's agent-mode success envelope),
{"error": {"code": "...", "message": "..."}, "exit": 3}  (its error envelope), {"stdout": "...", "stderr": "...", "exit": 1},
each with an optional "sleep" (seconds). A list is a sequence: the n-th call of that route gets the n-th SPEC and the last
repeats. Every call is recorded: argv, stdin, the names and values of the DT_ and DTCTL_ variables except the token, the
token's sha256 (never the token) and the process id.
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import time

TOKEN = "DT_API_TOKEN"


def _record(path: str, argv: list[str], stdin: str) -> None:
    token = os.environ.get(TOKEN)
    entry = {
        "argv": argv,
        "stdin": stdin,
        "pid": os.getpid(),
        "env": {k: v for k, v in os.environ.items() if k.startswith(("DT_", "DTCTL_")) and k != TOKEN},
        "env_names": sorted(os.environ),
        "token_sha256": hashlib.sha256(token.encode()).hexdigest() if token else None,
    }
    os.makedirs(path, exist_ok=True)  # one file per call: runs may overlap, so nothing is shared
    with open(os.path.join(path, f"{time.time_ns()}-{os.getpid()}.json"), "w", encoding="utf-8") as handle:
        json.dump(entry, handle)


def _counter(state_path: str, key: str) -> int:
    state: dict[str, int] = {}
    if os.path.exists(state_path):
        with open(state_path, encoding="utf-8") as handle:
            state = json.load(handle)
    n = state.get(key, 0)
    state[key] = n + 1
    with open(state_path, "w", encoding="utf-8") as handle:
        json.dump(state, handle)
    return n


def _pick(scenario: dict, key: str) -> object:
    for index, route in enumerate(scenario.get("routes", [])):
        if route["match"] in key:
            response = route["response"]
            if isinstance(response, list):
                n = _counter(scenario["state"], f"route-{index}")
                return response[min(n, len(response) - 1)]
            return response
    return scenario.get("default", {"records": []})


def main(argv: list[str]) -> int:
    scenario_path = os.environ.get("FAKE_DTCTL_SCENARIO")
    if not scenario_path:
        sys.stderr.write("fake dtctl: no scenario\n")
        return 2
    with open(scenario_path, encoding="utf-8") as handle:
        scenario = json.load(handle)
    stdin = sys.stdin.read() if "-f" in argv and "-" in argv else ""
    _record(scenario["calls"], argv, stdin)
    if not argv or argv[0] not in ("query", "get") or "-A" not in argv:
        sys.stderr.write("fake dtctl: usage error\n")
        return 2
    spec = _pick(scenario, f"{stdin} {' '.join(argv)}")
    assert isinstance(spec, dict)
    if spec.get("sleep"):
        time.sleep(float(spec["sleep"]))
        marker = scenario.get("finished")
        if marker:  # proves the process was not killed while it slept
            with open(marker, "a", encoding="utf-8") as handle:
                handle.write("finished\n")
    if "error" in spec:
        sys.stdout.write(json.dumps({"ok": False, "error": spec["error"]}))
        return int(spec.get("exit", 1))
    if "stdout" in spec or "stderr" in spec:
        sys.stdout.write(spec.get("stdout", ""))
        sys.stderr.write(spec.get("stderr", ""))
        return int(spec.get("exit", 0))
    body = spec.get("result") or {"kind": "records", "records": spec.get("records", [])}
    sys.stdout.write(json.dumps({"ok": True, "result": body, "context": spec.get("context", {})}))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
