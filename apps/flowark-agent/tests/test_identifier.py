"""What kind of identifier a question names: object id (the default) or correlation id (docs/design/ai-agents.md 4c)."""

from __future__ import annotations

import pytest

from flowark_agent.identifier import classify_identifier, other_role


@pytest.mark.parametrize(
    ("question", "identifier"),
    [
        ("What happened to order ORD-F58611?", "ORD-F58611"),
        ("what happened to payment PAY-20261109-4829", "PAY-20261109-4829"),
        ("Where is order 123?", "123"),
        ("Is customer 88 affected?", "88"),
        ("show me client CL-0042", "CL-0042"),
        ("was shipment SHP_77831 created in every system", "SHP_77831"),
        ("What happened to ORD-9730CF (the object id)?", "ORD-9730CF"),
    ],
)
def test_a_resource_id_is_an_object_id(question: str, identifier: str) -> None:
    assert classify_identifier(question, identifier) == "object_id"


@pytest.mark.parametrize(
    ("question", "identifier"),
    [
        ("What happened to gen-134521-5-order?", "gen-134521-5-order"),
        ("trace ui-zfsjp8yt please", "ui-zfsjp8yt"),
        ("look up 3f2504e0-4f89-11d3-9a0c-0305e82c3301", "3f2504e0-4f89-11d3-9a0c-0305e82c3301"),
        ("what is trace c0fdd7477eee88056ea997a1ca1635b4", "c0fdd7477eee88056ea997a1ca1635b4"),
        ("find corr-abc-123", "corr-abc-123"),
        ("request req-77ab", "req-77ab"),
    ],
)
def test_an_id_with_the_shape_of_a_correlation_id_is_one(question: str, identifier: str) -> None:
    assert classify_identifier(question, identifier) == "correlation_id"


@pytest.mark.parametrize(
    ("question", "identifier", "expected"),
    [
        ("Search the correlation id abc", "abc", "correlation_id"),
        ("what happened to request id ORD-F58611", "ORD-F58611", "correlation_id"),
        ("find x-correlation-id 12345", "12345", "correlation_id"),
        ("trace id 4bf92f", "4bf92f", "correlation_id"),
        ("the order id is gen-1-order", "gen-1-order", "object_id"),
        ("object id abc-1", "abc-1", "object_id"),
        ("primary key ORD-1", "ORD-1", "object_id"),
    ],
)
def test_words_in_the_question_beat_the_shape(question: str, identifier: str, expected: str) -> None:
    assert classify_identifier(question, identifier) == expected


def test_the_models_choice_decides_only_when_nothing_else_does() -> None:
    assert (
        classify_identifier("what happened to abc77", "abc77", model_role="correlation_id")
        == "correlation_id"
    )
    assert classify_identifier("what happened to abc77", "abc77", model_role="object_id") == "object_id"
    # a decisive shape wins over the model
    assert classify_identifier("look at ORD-F58611", "ORD-F58611", model_role="correlation_id") == "object_id"
    assert (
        classify_identifier("look at gen-134521-5-order", "gen-134521-5-order", model_role="object_id")
        == "correlation_id"
    )


def test_the_default_is_an_object_id() -> None:
    assert classify_identifier("what happened to abc77", "abc77") == "object_id"
    assert classify_identifier("anything", None) == "object_id"


def test_the_other_role() -> None:
    assert other_role("object_id") == "correlation_id"
    assert other_role("correlation_id") == "object_id"
