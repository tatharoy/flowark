"""Intent detection (M2g): the words and the scope decide, the model's hint only breaks a tie."""

from __future__ import annotations

import pytest

from flowark_agent.intent import INTENTS, NO_IDENTIFIER_INTENTS, detect_intent, is_ranking


def intent(question: str, **scope: object) -> str:
    base: dict[str, object] = {"identifier": None, "workflow_id": None, "system_id": None}
    return detect_intent(question, **{**base, **scope})  # type: ignore[arg-type]


@pytest.mark.parametrize(
    ("question", "scope", "expected"),
    [
        ("What happened to order ORD-F58611?", {"identifier": "ORD-F58611"}, "identifier_outcome"),
        ("Where did order ORD-FE70B9 stop?", {"identifier": "ORD-FE70B9"}, "identifier_outcome"),
        ("Is Order Gateway healthy?", {"system_id": 4}, "system_issues"),
        ("Any issues in Product API?", {"system_id": 5}, "system_issues"),
        ("Show all errors for Fulfillment Worker in the last hour", {"system_id": 6}, "system_issues"),
        ("Did anything fail in Place Order in the last hour?", {"workflow_id": 2}, "workflow_issues"),
        ("Is the Place Order workflow healthy?", {"workflow_id": 2}, "workflow_issues"),
        ("Show recent problems for the ShopFlark services", {}, "problems"),
        ("Are there open problems for Order Gateway?", {"system_id": 4}, "problems"),
        ("Any alerts right now?", {}, "problems"),
        ("Which system is slowest in Place Order right now?", {"workflow_id": 2}, "performance"),
        ("Are requests to Product API slow in the last 30 minutes?", {"system_id": 5}, "performance"),
        ("Is order placement slower than yesterday?", {"workflow_id": 2}, "performance"),
        ("What is the latency of Product API?", {"system_id": 5}, "performance"),
        ("Why was order ORD-F58611 slow?", {"identifier": "ORD-F58611"}, "trace"),
        (
            "Show the trace for correlation id gen-134521-5-order",
            {"identifier": "gen-134521-5-order"},
            "trace",
        ),
        ("Which span failed in the trace for order ORD-5ACEE4?", {"identifier": "ORD-5ACEE4"}, "trace"),
        ("Is Kafka healthy?", {"system_id": 8}, "vague"),  # replaced below: infra needs the flag
        ("What is wrong?", {}, "vague"),
        ("Is anything broken?", {}, "vague"),
    ],
)
def test_should_detect_the_intent_from_the_words_and_the_scope(
    question: str, scope: dict[str, object], expected: str
) -> None:
    if question == "Is Kafka healthy?":
        assert intent(question, system_id=8, system_infra=True) == "infra"
        assert intent(question, system_id=8) == "system_issues"
        return
    assert intent(question, **scope) == expected


def test_should_not_treat_an_id_question_with_the_word_problem_as_a_problems_question() -> None:
    assert intent("What problems did order ORD-1 have?", identifier="ORD-1") == "identifier_outcome"


def test_should_take_the_hint_only_when_nothing_else_decides() -> None:
    assert (
        detect_intent("hmm", identifier=None, workflow_id=None, system_id=None, hint="problems") == "problems"
    )
    assert (
        detect_intent("hmm", identifier=None, workflow_id=None, system_id=None, hint="system_issues")
        == "vague"
    )
    assert (
        detect_intent("hmm", identifier=None, workflow_id=None, system_id=3, hint="problems")
        == "system_issues"
    )
    assert detect_intent("hmm", identifier=None, workflow_id=None, system_id=None, hint="bogus") == "vague"


def test_should_know_the_intents_that_run_without_an_identifier() -> None:
    assert NO_IDENTIFIER_INTENTS == {"system_issues", "workflow_issues"}
    assert NO_IDENTIFIER_INTENTS <= INTENTS


def test_should_rank_only_when_the_question_asks_for_the_slowest() -> None:
    assert is_ranking("Which system is slowest in Place Order right now?")
    assert is_ranking("which service is slow?")
    assert not is_ranking("Are requests to Product API slow in the last 30 minutes?")
