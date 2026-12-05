"""The golden evals, replayed offline: recorded tool outputs and a scripted model. Run on every prompt or adapter change."""

from __future__ import annotations

from pathlib import Path

import pytest

from evals.runner import CASES, check, load_case, run_case


@pytest.mark.parametrize("path", CASES, ids=lambda p: Path(p).stem)
async def test_golden_case(path: Path) -> None:
    case = load_case(path)
    outcome, sleeps = await run_case(case)
    assert check(case, outcome, sleeps) == []


def test_there_is_a_golden_set() -> None:
    assert len(CASES) >= 6
