"""Eval runner: replays a golden case offline (recorded Flowark-tool responses, recorded adapter outputs, a scripted
FakeModel) and checks the plan, the findings and the answer. No network, no live tool, no model key."""

from __future__ import annotations

import copy
import json
from pathlib import Path
from typing import Any

from flowark_agent.adapters import ReplayAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.harness import RunOutcome, connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

EVALS = Path(__file__).resolve().parent
CASES = sorted((EVALS / "cases").glob("*.json"))


def load_case(path: Path) -> dict[str, Any]:
    return json.loads(path.read_text(encoding="utf-8"))  # type: ignore[no-any-return]


def base_tools() -> dict[str, Any]:
    return json.loads((EVALS / "data" / "shopflark_tools.json").read_text(encoding="utf-8"))  # type: ignore[no-any-return]


def _script(raw: dict[str, list[Any]]) -> dict[str, list[Any]]:
    return {k: [v if isinstance(v, str) else json.dumps(v) for v in replies] for k, replies in raw.items()}


async def run_case(case: dict[str, Any], model: Any | None = None) -> tuple[RunOutcome, list[float]]:
    tools = base_tools()
    tools.update(copy.deepcopy(case.get("tools", {})))
    caps = {tool: list(ops) for tool, ops in case.get("connectors", {}).items()}
    request = run_request(
        case["question"],
        run_id=f"eval-{case['name']}",
        limits=case.get("limits"),
        connectors=connectors(*caps.items()),
        **({"hints": case["hints"]} if "hints" in case else {}),
    )
    adapters = [ReplayAdapter(tool, case.get("recordings", [])) for tool in caps]
    sleeps: list[float] = []
    fake = model or FakeModel(_script(case["model"]), strict=False)
    outcome = await run_offline(
        request=request,
        tool_responses=tools,
        model=fake,
        adapters=adapters,
        config=AgentConfig.model_validate(case.get("config", {})),
        choose=case.get("choose"),
        sleeps=sleeps,
    )
    return outcome, sleeps


def _get(row: dict[str, Any], dotted: str) -> Any:
    value: Any = row
    for part in dotted.split("."):
        value = value.get(part) if isinstance(value, dict) else None
    return value


def check(case: dict[str, Any], outcome: RunOutcome, sleeps: list[float]) -> list[str]:
    """Returns the failed expectations (empty list = pass)."""
    expect = case["expect"]
    bad: list[str] = []
    types = [e["type"] for e in outcome.events]
    if types[-2:] != ["answer", "usage"]:
        bad.append(f"events should end with answer, usage; got {types[-3:]}")
    seqs = [e["seq"] for e in outcome.events]
    if seqs != list(range(len(seqs))):
        bad.append("seq is not 0..n")
    if "clarifications" in expect and types.count("clarify") != expect["clarifications"]:
        bad.append(f"clarify events: {types.count('clarify')}")
    plan_systems = {s["systemId"] for p in outcome.of("plan") for s in p["steps"]}
    if "plan_systems" in expect and plan_systems != set(expect["plan_systems"]):
        bad.append(f"plan systems {sorted(plan_systems)}")
    for sid in expect.get("plan_excludes", []):
        if sid in plan_systems:
            bad.append(f"plan has a step on {sid}")
    if "plan_signals" in expect:
        signals = {s["signal"] for p in outcome.of("plan") for s in p["steps"]}
        if signals != set(expect["plan_signals"]):
            bad.append(f"plan signals {sorted(signals)}")
    for name, fields in expect.get("rows", {}).items():
        row = outcome.row(name)
        for key, wanted in fields.items():
            if key.endswith("~"):
                if wanted.lower() not in str(_get(row, key[:-1]) or "").lower():
                    bad.append(f"{name}.{key[:-1]} lacks {wanted!r}: {_get(row, key[:-1])!r}")
            elif _get(row, key) != wanted:
                bad.append(f"{name}.{key} = {_get(row, key)!r}, expected {wanted!r}")
    if "headline~" in expect and expect["headline~"].lower() not in outcome.answer["headline"].lower():
        bad.append(f"headline {outcome.answer['headline']!r}")
    if "reads" in expect and outcome.hub and outcome.hub.reads != expect["reads"]:
        bad.append(f"reads {outcome.hub.reads}")
    if "sleeps" in expect and sleeps != expect["sleeps"]:
        bad.append(f"sleeps {sleeps}")
    purposes = [c[1] for c in outcome.model_calls]
    for purpose, count in expect.get("model_calls", {}).items():
        if purposes.count(purpose) != count:
            bad.append(f"model calls for {purpose}: {purposes.count(purpose)}")
    for purpose, needles in expect.get("prompt_contains", {}).items():
        prompt = "\n".join(c[3] for c in outcome.model_calls if c[1] == purpose)
        bad += [f"{purpose} prompt lacks {n!r}" for n in needles if n not in prompt]
    for purpose, needles in expect.get("prompt_excludes", {}).items():
        prompt = "\n".join(c[3] for c in outcome.model_calls if c[1] == purpose)
        bad += [f"{purpose} prompt contains {n!r}" for n in needles if n in prompt]
    return bad
