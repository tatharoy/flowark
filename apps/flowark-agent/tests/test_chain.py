"""Following the correlation id: which id is taken from the first lines."""

from __future__ import annotations

from flowark_agent.chain import correlation_ids_of, pick_correlation_id


def test_structured_correlation_fields_count_in_any_spelling() -> None:
    for key in ("correlationId", "correlation_id", "x-correlation-id", "correlation.id", "X-Correlation-Id"):
        assert correlation_ids_of({key: "ui-zfsjp8yt", "content": "hello"}) == {"ui-zfsjp8yt"}


def test_other_ids_are_not_correlation_ids() -> None:
    row = {
        "trace_id": "c0fdd7477eee88056ea997a1ca1635b4",
        "requestId": "req-123456",
        "orderId": "ORD-F58611",
        "span.id": "abcdef12",
    }
    assert correlation_ids_of(row) == set()


def test_text_forms_in_the_message() -> None:
    assert correlation_ids_of({"content": "Placing order ORD-1 corr=ui-zfsjp8yt done"}) == {"ui-zfsjp8yt"}
    assert correlation_ids_of({"content": "handled correlationId=gen-134521-5-order."}) == {
        "gen-134521-5-order"
    }
    assert correlation_ids_of({"message": 'payload {"correlationId":"abc-123456"}'}) == {"abc-123456"}
    assert correlation_ids_of({"content": "correlation id: ui-zfsjp8yt, retrying"}) == {"ui-zfsjp8yt"}


def test_a_value_that_is_too_short_or_not_a_token_is_ignored() -> None:
    assert correlation_ids_of({"correlationId": "a1"}) == set()
    assert correlation_ids_of({"correlationId": "has spaces in it"}) == set()
    assert correlation_ids_of({"content": "corr=x"}) == set()
    assert correlation_ids_of({"correlationId": 12345678}) == set()


def test_the_most_frequent_id_wins_counted_once_per_row() -> None:
    rows = {
        1: [
            {"content": "a corr=aaaaaa-1"},
            {"correlationId": "bbbbbb-2"},
            {"content": "again corr=bbbbbb-2 corr=bbbbbb-2"},
        ],
        2: [{"correlationId": "bbbbbb-2"}, {"correlationId": "aaaaaa-1"}],
    }
    followed = pick_correlation_id(rows, "ORD-F58611")
    assert followed is not None and followed.correlation_id == "bbbbbb-2" and followed.system_id == 1


def test_a_tie_goes_to_the_first_seen() -> None:
    rows = {7: [{"correlationId": "first-id-1"}], 8: [{"correlationId": "second-id-2"}]}
    followed = pick_correlation_id(rows, None)
    assert followed is not None and followed.correlation_id == "first-id-1" and followed.system_id == 7


def test_the_typed_id_is_never_followed() -> None:
    rows = {1: [{"correlationId": "UI-ZFSJP8YT"}, {"content": "corr=ui-zfsjp8yt"}]}
    assert pick_correlation_id(rows, "ui-zfsjp8yt") is None
    mixed = {1: [{"correlationId": "ui-zfsjp8yt"}, {"correlationId": "other-id-9"}]}
    followed = pick_correlation_id(mixed, "ui-zfsjp8yt")
    assert followed is not None and followed.correlation_id == "other-id-9"


def test_no_rows_no_follow() -> None:
    assert pick_correlation_id({}, "ORD-1") is None
    assert pick_correlation_id({1: [{"content": "nothing here"}]}, "ORD-1") is None
