"""A malformed model draft never costs the user the findings; one system seen by several signals has one honest row."""

from __future__ import annotations

import copy

from evals.runner import CASES, load_case, run_case
from flowark_agent.graph import merge_findings


def _finding(status: str, summary: str) -> dict:
    return {
        "systemId": 1,
        "systemName": "Order Gateway",
        "status": status,
        "confidence": "confirmed",
        "summary": summary,
        "evidence": [],
        "sources": [],
        "linkIds": [],
        "tokens": {"input": 1, "output": 1},
    }


def test_a_confirmed_ok_beats_a_signal_that_could_not_tell() -> None:
    merged = merge_findings([_finding("ok", "logs fine"), _finding("unknown", "trace had no spans")])
    assert merged["status"] == "ok"
    assert merged["summary"] == "logs fine"  # one line: the row that decided, not a paragraph of both


def test_a_failure_beats_everything_and_an_effect_beats_ok() -> None:
    assert (
        merge_findings([_finding("ok", "a"), _finding("failed", "b"), _finding("unknown", "c")])["status"]
        == "failed"
    )
    assert merge_findings([_finding("ok", "a"), _finding("affected", "b")])["status"] == "affected"
    assert merge_findings([_finding("not_checked", "a"), _finding("unknown", "b")])["status"] == "unknown"


async def test_an_answer_draft_with_overlong_lines_is_cut_and_still_sent() -> None:
    path = next(p for p in CASES if p.stem == "order-failed-at-payment")
    case = copy.deepcopy(load_case(path))
    case["model"]["answer"][0]["followUps"] = ["x" * 400, "second"]
    case["model"]["answer"][0]["assumptions"] = ["y" * 250]
    outcome, _ = await run_case(case)
    answer = outcome.answer
    assert all(len(f) <= 200 for f in answer["followUps"])
    assert all(len(a) <= 200 for a in answer["assumptions"])
    assert answer["systems"] and answer["headline"]
