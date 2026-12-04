"""Eval runner: replays a golden case offline (recorded Flowark-tool responses, recorded adapter outputs, a scripted
FakeModel) and checks the plan, the findings and the answer. No network, no live tool, no model key."""

from __future__ import annotations

import copy
import json
from pathlib import Path
from typing import Any

from flowark_agent.adapters import ReplayAdapter
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.adapter_schema import AdapterRequest, AdapterResult
from flowark_agent.harness import RunOutcome, connectors, run_offline, run_request
from flowark_agent.llm import FakeModel

EVALS = Path(__file__).resolve().parent
CASES = sorted((EVALS / "cases").glob("*.json"))


class RecordingReplay(ReplayAdapter):
    """Replays recorded tool output and remembers the log searches it was asked for."""

    def __init__(self, tool: str, recordings: list[dict[str, Any]]) -> None:
        super().__init__(tool, recordings)
        self.searched: list[str] = []

    async def execute(self, request: AdapterRequest) -> AdapterResult:
        if request.operation.value == "search_logs":
            self.searched.append(request.query or "")
        return await super().execute(request)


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
    adapters = [RecordingReplay(tool, case.get("recordings", [])) for tool in caps]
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
    outcome.searched_queries = [q for a in adapters for q in a.searched]
    return outcome, sleeps


def _get(row: dict[str, Any], dotted: str) -> Any:
    value: Any = row
    for part in dotted.split("."):
        if isinstance(value, list):
            value = value[int(part)] if part.isdigit() and int(part) < len(value) else None
        else:
            value = value.get(part) if isinstance(value, dict) else None
    return value


SUBAGENT_PURPOSES = {"log", "trace", "health"}
ROW_MAX = 110  # one short line per row; the detail is in the incident summary
EXTERNAL_ROW_MAX = 150


def check(case: dict[str, Any], outcome: RunOutcome, sleeps: list[float]) -> list[str]:
    """Returns the failed expectations (empty list = pass)."""
    expect = case["expect"]
    bad: list[str] = []
    types = [e["type"] for e in outcome.events]
    if types[-1:] != ["trace"]:
        bad.append(f"the agent trail should be the last event; got {types[-2:]}")
    types = [t for t in types if t != "trace"]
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
    if "verdict" in expect and outcome.answer.get("verdict") != expect["verdict"]:
        bad.append(f"verdict {outcome.answer.get('verdict')!r}, expected {expect['verdict']!r}")
    for key in expect.get("answer_lacks", []):
        if outcome.answer.get(key):
            bad.append(f"the answer has {key}: {outcome.answer[key]!r}")
    for line in expect.get("assumptions_include", []):
        if line not in outcome.answer.get("assumptions", []):
            bad.append(f"assumption {line!r} is missing: {outcome.answer.get('assumptions')}")
    if "queries_roles" in expect:
        roles = [r.get("identifierRole") for r in outcome.queries_requests]
        if roles != expect["queries_roles"]:
            bad.append(f"get_queries roles {roles}, expected {expect['queries_roles']}")
    if "queries_errors_only" in expect:
        flags = [r.get("errorsOnly") for r in outcome.queries_requests]
        if flags != expect["queries_errors_only"]:
            bad.append(f"get_queries errorsOnly {flags}, expected {expect['queries_errors_only']}")
    if (
        "scope_window" in expect
        and (outcome.answer.get("scope") or {}).get("window") != expect["scope_window"]
    ):
        bad.append(f"scope window {(outcome.answer.get('scope') or {}).get('window')!r}")
    if (
        "scope_role" in expect
        and (outcome.answer.get("scope") or {}).get("identifierRole") != expect["scope_role"]
    ):
        bad.append(f"scope role {(outcome.answer.get('scope') or {}).get('identifierRole')!r}")
    if (
        "scope_correlation_id" in expect
        and (outcome.answer.get("scope") or {}).get("correlationId") != expect["scope_correlation_id"]
    ):
        bad.append(f"scope correlationId {(outcome.answer.get('scope') or {}).get('correlationId')!r}")
    for needle in expect.get(
        "searched_excludes", []
    ):  # a database or broker's log query must never have been run
        if any(needle in q for q in outcome.searched_queries):
            bad.append(f"a log search ran for {needle!r}")
    if "reads" in expect and outcome.hub and outcome.hub.reads != expect["reads"]:
        bad.append(f"reads {outcome.hub.reads}")
    if "sleeps" in expect and sleeps != expect["sleeps"]:
        bad.append(f"sleeps {sleeps}")
    purposes = [c[1] for c in outcome.model_calls]
    rules = case.get("config", {}).get("subagents", {}).get("judge", "rules") == "rules"
    if rules:  # the dtctl reads need no AI: only the orchestrator (focus, plan, answer) calls a model
        used = {p.split(":")[0] for p in purposes} & SUBAGENT_PURPOSES
        if used:
            bad.append(f"subagents called a model under rules: {sorted(used)}")
        for r in outcome.answer["systems"]:
            limit = EXTERNAL_ROW_MAX if r.get("observedFrom") else ROW_MAX
            if len(r["summary"]) > limit or chr(10) in r["summary"]:
                bad.append(
                    f"{r['systemName']}: the row is not one short line ({len(r['summary'])} characters)"
                )
    if "model_purposes" in expect and sorted({p.split(":")[0] for p in purposes}) != sorted(
        expect["model_purposes"]
    ):
        bad.append(f"model purposes {sorted({p.split(':')[0] for p in purposes})}")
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
