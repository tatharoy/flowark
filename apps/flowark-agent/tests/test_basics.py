from __future__ import annotations

import io
import json
from pathlib import Path

import pytest

from flowark_agent.config import Settings, load_settings
from flowark_agent.llm import FakeModel, ModelError, ModelReply, cost_for
from flowark_agent.masking import luhn_ok, mask
from flowark_agent.runlog import RunLogger


def test_default_models() -> None:
    a = Settings().agent
    assert (a.models.orchestrator, a.models.log, a.models.trace, a.models.health) == (
        "claude-sonnet-5-5",
        "claude-haiku-5-5",
        "claude-haiku-5-5",
        "claude-haiku-5-5",
    )


def test_default_orchestrator_limits() -> None:
    lim = Settings().agent.limits.orchestrator
    assert (lim.max_turns, lim.max_tokens) == (12, 60_000)


def test_default_subagent_limits() -> None:
    lim = Settings().agent.limits.subagent
    assert (lim.max_turns, lim.max_tokens) == (6, 20_000)


def test_default_retries() -> None:
    r = Settings().agent.retries
    assert (r.max, r.backoff, r.backoff_base_seconds) == (2, "exponential", 1.0)


def test_default_concurrency_is_the_connectors_own_cap() -> None:
    assert Settings().agent.concurrency.per_tool is None


def test_default_logging_level_is_full() -> None:
    assert Settings().agent.logging.level == "full"


def test_default_llm_is_direct_anthropic_without_gateway_or_key() -> None:
    llm = Settings().agent.llm
    assert (llm.route, llm.provider, llm.key_ref) == ("direct", "anthropic", None)
    assert (llm.gateway.url, llm.gateway.api_style, llm.gateway.headers) == (None, None, {})


def test_default_pricing_is_shipped() -> None:
    p = Settings().agent.pricing
    assert p["claude-sonnet-5-5"].input > 0 and p["claude-haiku-5-5"].output > 0


def test_environment_overrides_a_default(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("FLOWARK_AGENT__MODELS__ORCHESTRATOR", "my-model")
    monkeypatch.setenv("FLOWARK_AGENT__LOGGING__LEVEL", "metadata")
    a = load_settings(Path("does-not-exist.yml")).agent
    assert a.models.orchestrator == "my-model" and a.logging.level == "metadata"
    assert a.models.log == "claude-haiku-5-5"


def test_yaml_file_overrides_and_environment_wins(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    f = tmp_path / "application.yml"
    f.write_text(
        "agent:\n  retries:\n    max: 5\n  limits:\n    subagent:\n      max-turns: 3\n      max-tokens: 999\n"
        "  logging:\n    level: off\n",
        encoding="utf-8",
    )
    monkeypatch.setenv("FLOWARK_AGENT__LOGGING__LEVEL", "metadata")
    a = load_settings(f).agent
    assert a.retries.max == 5 and a.limits.subagent.max_turns == 3
    assert a.logging.level == "metadata"


def test_mask_email_card_iban_phone_and_keeps_identifiers() -> None:
    text = "mail bob@example.com card 4111 1111 1111 1111 iban DE89 3704 0044 0532 0130 00 call +49 170 1234567 order ord-1"
    out = mask(text, keep=("ord-1",))
    assert "[EMAIL]" in out and "[CARD]" in out and "[IBAN]" in out and "[PHONE]" in out and "ord-1" in out
    assert "bob@" not in out and "4111" not in out


def test_mask_leaves_non_luhn_numbers() -> None:
    assert mask("number 1234567890123456") == "number 1234567890123456"
    assert luhn_ok("4111111111111111")


def _logger(level: str) -> tuple[RunLogger, io.StringIO]:
    buf = io.StringIO()
    return RunLogger("run-1", level, stream=buf), buf


def test_log_off_writes_nothing() -> None:
    log, buf = _logger("off")
    log.log("run")
    assert buf.getvalue() == ""


def test_log_metadata_has_no_content() -> None:
    log, buf = _logger("metadata")
    log.log("model_call", content="secret prompt", tokens=(10, 5), model="m", durationMs=3)
    entry = json.loads(buf.getvalue())
    assert (
        entry["runId"] == "run-1" and entry["tokens"] == {"input": 10, "output": 5} and "content" not in entry
    )


def test_log_full_masks_and_caps_content() -> None:
    log, buf = _logger("full")
    log.log("tool_call", content="mail a@b.co " + "x" * 9000)
    entry = json.loads(buf.getvalue())
    assert "[EMAIL]" in entry["content"] and len(entry["content"]) <= 4000


async def test_fake_model_queue_and_cost() -> None:
    m = FakeModel({"plan": ["a", ("b", 10, 20)], "log": ["z"]}, strict=False)
    assert (await m.complete(model="x", purpose="plan", system="", user="")).text == "a"
    r = await m.complete(model="x", purpose="plan", system="", user="")
    assert (r.text, r.tokens_in) == ("b", 10)
    assert (await m.complete(model="x", purpose="log:3", system="", user="")).text == "z"
    with pytest.raises(ModelError):
        await m.complete(model="x", purpose="nope", system="", user="")
    cfg = Settings().agent.pricing
    assert cost_for(ModelReply("", 1_000_000, 0), "claude-sonnet-5-5", cfg) == (3.0, "price_list")
    assert cost_for(ModelReply("", 1, 1, cost=0.5), "claude-sonnet-5-5", cfg) == (0.5, "gateway")
