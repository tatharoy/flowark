from __future__ import annotations

import pytest

from evals.run_live import main


async def test_live_runner_refuses_without_the_switch(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.delenv("FLOWARK_AGENT_EVAL_LIVE", raising=False)
    assert await main([]) == 2
    assert "Live evals are off" in capsys.readouterr().out


async def test_live_runner_refuses_without_a_key_reference(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.setenv("FLOWARK_AGENT_EVAL_LIVE", "1")
    monkeypatch.delenv("FLOWARK_AGENT__LLM__KEY_REF", raising=False)
    assert await main([]) == 2
    assert "key-ref is not configured" in capsys.readouterr().out
