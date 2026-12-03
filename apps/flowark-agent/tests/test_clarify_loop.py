"""The orchestrator asks the user as many clarifying questions as it needs (up to `agent.clarify.max`), each with buttons."""

from __future__ import annotations

import pytest
from pydantic import ValidationError

from flowark_agent.config import AgentConfig, Settings, load_settings


def test_clarify_max_defaults_to_four_and_is_validated_between_one_and_eight(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    assert AgentConfig().clarify.max == 4
    assert AgentConfig.model_validate({"clarify": {"max": 8}}).clarify.max == 8
    for bad in (0, 9, -1):
        with pytest.raises(ValidationError):
            AgentConfig.model_validate({"clarify": {"max": bad}})
    monkeypatch.setenv("FLOWARK_AGENT__CLARIFY__MAX", "2")
    assert Settings().agent.clarify.max == 2


def test_clarify_max_comes_from_the_yaml_file(
    tmp_path: pytest.TempPathFactory, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("FLOWARK_AGENT__CLARIFY__MAX", raising=False)
    path = tmp_path / "application.yml"  # type: ignore[operator]
    path.write_text("agent:\n  clarify:\n    max: 3\n", encoding="utf-8")
    assert load_settings(path).agent.clarify.max == 3


# --- the loop -----------------------------------------------------------------------------------------------------

import copy  # noqa: E402
import json  # noqa: E402
from typing import Any  # noqa: E402

from evals.runner import base_tools  # noqa: E402
from flowark_agent.adapters import ReplayAdapter  # noqa: E402
from flowark_agent.harness import connectors, run_offline, run_request  # noqa: E402
from flowark_agent.llm import FakeModel  # noqa: E402

QUESTION_OPTIONS = [{"id": "a", "label": "Option A"}, {"id": "b", "label": "Option B"}]
STEP = {"summary": "x", "steps": [{"id": "s1", "systemId": 1, "signal": "health", "dependsOn": []}]}


def tools_with_two_workflows() -> dict[str, Any]:
    tools = copy.deepcopy(base_tools())
    tools["list_scope"]["workflows"].append(
        {"id": 2, "name": "Refund", "description": "Refunds", "systemIds": [1]}
    )
    return tools


async def go(
    question: str,
    focus: list[Any],
    choose: list[str] | None,
    *,
    max_questions: int = 4,
    tools: dict[str, Any] | None = None,
) -> tuple[Any, FakeModel]:
    script = {
        "focus": [f if isinstance(f, str) else json.dumps(f) for f in focus],
        "plan": [json.dumps(STEP)],
        "answer": [json.dumps({"headline": "No errors found."})],
    }
    model = FakeModel(script, strict=False)
    out = await run_offline(
        request=run_request(question, connectors=connectors(("Splunk", ["search_logs"]))),
        tool_responses=tools or tools_with_two_workflows(),
        model=model,
        adapters=[ReplayAdapter("Splunk", [])],
        config=AgentConfig.model_validate({"clarify": {"max": max_questions}}),
        choose=choose,
    )
    return out, model


def ask(question: str, options: list[dict[str, str]] | None = None, **rest: Any) -> dict[str, Any]:
    return {"clarify": {"question": question, "options": options or QUESTION_OPTIONS}, **rest}


async def test_two_questions_then_the_run_goes_on_with_the_answers() -> None:
    out, model = await go(
        "Are settlements slow right now?",
        [
            ask(
                "Which workflow do you mean?",
                [{"id": "workflow-1", "label": "Create Payment"}, {"id": "workflow-2", "label": "Refund"}],
            ),
            ask(
                "Which kind of problem?",
                [{"id": "k1", "label": "Errors"}, {"id": "k2", "label": "Slow responses"}],
                workflowId=2,
            ),
            {"workflowId": 2, "summary": "Refund"},
        ],
        ["workflow-2", "k2"],
    )
    clarify = out.of("clarify")
    assert [(c["index"], c["max"], c["allowText"]) for c in clarify] == [(1, 4, True), (2, 4, True)]
    assert out.answer["scope"]["workflowId"] == 2
    focus_prompts = [c[3] for c in model.calls if c[1] == "focus"]
    assert "You asked: Which workflow do you mean? The user answered: Refund" in focus_prompts[1]
    assert "Slow responses" in focus_prompts[2] and "Refund" in focus_prompts[2]


async def test_three_questions_are_asked_one_after_the_other() -> None:
    out, _ = await go(
        "Check the thing that broke",
        [
            ask("Which area?", QUESTION_OPTIONS),
            ask("Since when?", [{"id": "h", "label": "Last hour"}, {"id": "d", "label": "Today"}]),
            ask(
                "Which result do you want?",
                [{"id": "e", "label": "A list"}, {"id": "s", "label": "A summary"}],
            ),
            {"workflowId": 1, "summary": "Create Payment"},
        ],
        ["a", "h", "e"],
    )
    assert [c["index"] for c in out.of("clarify")] == [1, 2, 3]
    assert out.answer["verdict"] in {"success", "failed", "unclear"} and out.answer["systems"]


async def test_a_question_that_repeats_an_earlier_one_is_not_asked_again() -> None:
    out, _ = await go(
        "Check it",
        [
            ask("Which area should I check?"),
            ask("Which area should I check?", workflowId=1),
            {"workflowId": 1},
        ],
        ["a"],
    )
    assert len(out.of("clarify")) == 1 and out.of("answer")


async def test_a_question_whose_options_were_offered_before_is_not_asked_again() -> None:
    out, _ = await go(
        "Check it",
        [ask("Which area should I check?"), ask("Pick one of these please", workflowId=1), {"workflowId": 1}],
        ["a"],
    )
    assert len(out.of("clarify")) == 1


async def test_a_question_about_a_workflow_already_known_is_dropped() -> None:
    options = [{"id": "workflow-1", "label": "Create Payment"}, {"id": "workflow-2", "label": "Refund"}]
    out, _ = await go(
        "Errors in Create Payment", [ask("Which workflow?", options, workflowId=1), {"workflowId": 1}], None
    )
    assert out.of("clarify") == []


async def test_after_the_cap_the_run_goes_on_and_states_what_it_assumed() -> None:
    out, _ = await go(
        "Check it",
        [
            ask("Which area?"),
            ask("Which part of it?", [{"id": "c", "label": "C"}, {"id": "d", "label": "D"}], workflowId=2),
        ],
        ["a"],
        max_questions=1,
    )
    assert len(out.of("clarify")) == 1
    assert "Assumed Refund because the question stayed unclear." in out.answer["assumptions"]


async def test_after_the_cap_with_nothing_understood_the_answer_says_what_to_name() -> None:
    out, _ = await go(
        "Check the thing that broke",
        [{"summary": "nothing"}],
        ["text:no idea", "text:whatever"],
        max_questions=2,
    )
    assert [c["question"] for c in out.of("clarify")] == [
        "Which workflow should I look at?",
        "Which system should I look at?",
    ]
    answer = out.answer
    assert answer["verdict"] == "unclear" and answer["systems"] == []
    assert "Name an order id, a system or a workflow." in answer["headline"]
    assert out.queries_requests == []  # nothing was read


async def test_a_typed_answer_fills_the_identifier_and_the_window() -> None:
    out, model = await go(
        "What went wrong?",
        [{"summary": "nothing named"}, {"summary": "still nothing"}],
        ["text:order ORD-AB12CD yesterday"],
    )
    assert out.queries_requests[0]["identifier"] == "ORD-AB12CD"
    assert "Window: yesterday (UTC)" in out.answer["assumptions"]


async def test_a_typed_workflow_name_is_understood() -> None:
    out, _ = await go("What went wrong?", [{"summary": "nothing named"}], ["text:the refund one"])
    assert out.answer["scope"]["workflowId"] == 2


async def test_typed_text_is_masked_before_a_model_sees_it() -> None:
    _, model = await go(
        "What went wrong?",
        [{"summary": "nothing named"}, {"workflowId": 1}],
        ["text:mail bob@example.com about Refund"],
    )
    prompts = " ".join(c[3] for c in model.calls)
    assert "bob@example.com" not in prompts


async def test_nothing_is_asked_when_the_question_is_clear() -> None:
    out, _ = await go("Errors in Create Payment", [{"workflowId": 1, "summary": "Create Payment"}], None)
    assert out.of("clarify") == []
