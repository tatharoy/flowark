from __future__ import annotations

from flowark_agent.adapters.dynatrace import _threshold_of, _tiles
from flowark_agent.reduce import row_text


def test_a_dynatrace_log_record_reads_from_its_content_field() -> None:
    row = {"timestamp": "2026-11-05T09:14:01Z", "content": "ERROR fraud check timeout", "loglevel": "ERROR"}
    assert row_text(row) == "2026-11-05T09:14:01Z ERROR fraud check timeout"


def test_panels_carry_the_threshold_their_tile_sets() -> None:
    document = {
        "content": {
            "tiles": {
                "1": {
                    "title": "Failed",
                    "query": "timeseries f=avg(x)",
                    "visualizationSettings": {
                        "thresholds": [{"value": 5, "color": "amber"}, {"value": 10, "color": "red"}]
                    },
                },
                "2": {"title": "Calm", "query": "timeseries c=avg(y)"},
                "3": {"title": "Note", "type": "markdown"},
            }
        }
    }
    assert _tiles(document) == [
        {"panel": "Failed", "query": "timeseries f=avg(x)", "threshold": 10.0},
        {"panel": "Calm", "query": "timeseries c=avg(y)"},
    ]


def test_a_threshold_that_is_not_a_number_is_ignored() -> None:
    assert _threshold_of({"thresholds": [{"value": "high"}, {"value": True}, "x"]}) is None
    assert _threshold_of([{"a": {"thresholds": [{"value": 3}]}}]) == 3.0
