"""AI services beyond Anthropic: client selection, header secrets, config problems, usage and cost, fallback.

Fakes only: a fake chat object stands in for the LangChain class, so no key, no network and no provider library.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import httpx
import pytest

from flowark_agent.config import (
    AgentConfig,
    Gateway,
    GoogleSettings,
    Llm,
    Logging,
    Models,
    OpenAiSettings,
    Price,
    Settings,
    load_settings,
)
from flowark_agent.llm import ModelError, NoModel, cost_for
from flowark_agent.llm.factory import build_model, config_problems, select_client
from flowark_agent.llm.headers import redact, resolve_headers
from flowark_agent.secrets import resolve_secret
from tests.test_app import CASE, body, make_app, parse_sse

SECRET = "sk-very-secret-1234"


@dataclass
class FakeMessage:
    content: Any = "the answer"
    usage_metadata: dict[str, int] = field(default_factory=lambda: {"input_tokens": 120, "output_tokens": 30})


class FakeChat:
    def __init__(self, kwargs: dict[str, Any], message: FakeMessage | Exception | None = None) -> None:
        self.kwargs = kwargs
        self.message = message or FakeMessage()
        self.sent: list[Any] = []

    async def ainvoke(self, messages: list[Any]) -> FakeMessage:
        self.sent = messages
        if isinstance(self.message, Exception):
            raise self.message
        return self.message


class Factory:
    """A chat factory that remembers what it was asked to build."""

    def __init__(self, message: FakeMessage | Exception | None = None) -> None:
        self.message = message
        self.built: list[FakeChat] = []

    def __call__(self, kwargs: dict[str, Any]) -> FakeChat:
        chat = FakeChat(kwargs, self.message)
        self.built.append(chat)
        return chat


def settings(llm: Llm, models: Models | None = None, pricing: dict[str, Price] | None = None) -> Settings:
    extra: dict[str, Any] = {}
    if models is not None:
        extra["models"] = models
    if pricing is not None:
        extra["pricing"] = pricing
    return Settings(agent=AgentConfig(llm=llm, logging=Logging(level="off"), **extra))


MODELS = Models(orchestrator="gpt-x", log="gpt-x-mini", trace="gpt-x-mini", health="gpt-x-mini")
PRICING = {"gpt-x": Price(input=2.0, output=8.0), "gpt-x-mini": Price(input=0.5, output=2.0)}


@pytest.fixture(autouse=True)
def _env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TEST_LLM_KEY", SECRET)
    monkeypatch.setenv("TEST_GW_TOKEN", "gw-token-9876")


# --- provider selection ----------------------------------------------------------------------------------------


def test_default_is_anthropic_and_new_keys_are_off_by_default() -> None:
    llm = Settings().agent.llm
    assert select_client(llm) == "anthropic"
    assert (llm.openai.organization, llm.openai.project) == (None, None)
    assert (llm.google.vertex, llm.google.project, llm.google.region, llm.google.credentials_file) == (
        False,
        None,
        None,
        None,
    )
    assert (llm.gateway.auth_header, llm.gateway.auth_prefix) == (None, None)


@pytest.mark.parametrize(
    ("llm", "client"),
    [
        (Llm(provider="openai"), "openai"),
        (Llm(provider="google"), "google"),
        (Llm(provider="anthropic", route="gateway", gateway=Gateway(url="https://gw")), "anthropic-gateway"),
        (Llm(provider="openai", route="gateway", gateway=Gateway(url="https://gw")), "openai-gateway"),
        (
            Llm(provider="anthropic", route="gateway", gateway=Gateway(url="https://gw", api_style="openai")),
            "openai-gateway",
        ),
        (Llm(provider="gateway", gateway=Gateway(url="https://gw", api_style="openai")), "openai-gateway"),
        (
            Llm(provider="gateway", gateway=Gateway(url="https://gw", api_style="anthropic")),
            "anthropic-gateway",
        ),
        (Llm(provider="anthropic", route="gateway"), "anthropic"),  # no url: as before, goes direct
    ],
)
def test_the_provider_and_api_style_select_the_client(llm: Llm, client: str) -> None:
    assert select_client(llm) == client


def test_bedrock_style_says_it_is_not_supported_yet() -> None:
    llm = Llm(provider="gateway", gateway=Gateway(url="https://gw", api_style="bedrock"))
    with pytest.raises(ModelError, match="bedrock.*not supported yet"):
        select_client(llm)


def test_provider_gateway_needs_an_api_style() -> None:
    with pytest.raises(ModelError, match="api-style"):
        select_client(Llm(provider="gateway", gateway=Gateway(url="https://gw")))


def test_google_has_no_gateway_route() -> None:
    with pytest.raises(ModelError, match="google"):
        select_client(Llm(provider="google", route="gateway", gateway=Gateway(url="https://gw")))


# --- the model factory -----------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    "llm",
    [
        Llm(),
        Llm(provider="openai"),
        Llm(provider="google"),
        Llm(provider="gateway", gateway=Gateway(url="https://gw", api_style="openai")),
    ],
)
def test_without_a_key_the_model_is_the_no_model_that_falls_back(llm: Llm) -> None:
    assert isinstance(build_model(settings(llm, MODELS, PRICING)), NoModel)


def test_a_gateway_without_a_url_says_so() -> None:
    model = build_model(
        settings(Llm(provider="gateway", gateway=Gateway(api_style="openai")), MODELS, PRICING)
    )
    assert isinstance(model, NoModel)
    assert "gateway.url" in model.message


def test_a_broken_selection_becomes_a_model_that_fails_with_the_reason() -> None:
    model = build_model(settings(Llm(provider="gateway", gateway=Gateway(url="https://gw"))))
    assert isinstance(model, NoModel) and "api-style" in model.message


def test_google_vertex_needs_no_key_but_a_project_and_a_region() -> None:
    vertex = Llm(provider="google", google=GoogleSettings(vertex=True, project="p", region="europe-west4"))
    assert not isinstance(build_model(settings(vertex, MODELS, PRICING)), NoModel)
    no_project = Llm(provider="google", google=GoogleSettings(vertex=True))
    problems = config_problems(settings(no_project, MODELS, PRICING).agent)
    assert any("google.project" in p for p in problems) and any("google.region" in p for p in problems)


# --- what each client sends ------------------------------------------------------------------------------------


async def test_openai_sends_key_organization_and_project() -> None:
    factory = Factory()
    llm = Llm(
        provider="openai",
        key_ref="env:TEST_LLM_KEY",
        openai=OpenAiSettings(organization="org-1", project="proj-2"),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai": factory})
    await model.complete(model="gpt-x", purpose="answer", system="sys", user="usr")
    kwargs = factory.built[0].kwargs
    assert kwargs["model"] == "gpt-x" and kwargs["api_key"] == SECRET
    assert kwargs["default_headers"] == {"OpenAI-Organization": "org-1", "OpenAI-Project": "proj-2"}
    assert "base_url" not in kwargs
    assert factory.built[0].sent == [("system", "sys"), ("human", "usr")]


async def test_openai_without_organization_sends_no_headers() -> None:
    factory = Factory()
    llm = Llm(provider="openai", key_ref="env:TEST_LLM_KEY")
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai": factory})
    await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert factory.built[0].kwargs.get("default_headers") in (None, {})


async def test_google_gemini_api_key() -> None:
    factory = Factory()
    llm = Llm(provider="google", key_ref="env:TEST_LLM_KEY")
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"google": factory})
    await model.complete(model="gemini-x", purpose="answer", system="s", user="u")
    kwargs = factory.built[0].kwargs
    assert kwargs["model"] == "gemini-x" and kwargs["google_api_key"] == SECRET
    assert not kwargs.get("vertexai")


async def test_google_vertex_project_region_and_credentials_file() -> None:
    factory = Factory()
    llm = Llm(
        provider="google",
        google=GoogleSettings(
            vertex=True, project="proj", region="us-east5", credentials_file="/run/sa.json"
        ),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"google": factory})
    await model.complete(model="gemini-x", purpose="answer", system="s", user="u")
    kwargs = factory.built[0].kwargs
    assert kwargs["vertexai"] is True
    assert (kwargs["project"], kwargs["location"], kwargs["credentials_file"]) == (
        "proj",
        "us-east5",
        "/run/sa.json",
    )
    assert "google_api_key" not in kwargs


async def test_openai_style_gateway_default_auth_is_a_bearer_key_and_headers_resolve() -> None:
    factory = Factory()
    llm = Llm(
        provider="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(
            url="https://gw.example/v1",
            api_style="openai",
            headers={"X-Team": "payments", "X-Gateway-Token": "env:TEST_GW_TOKEN"},
        ),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": factory})
    await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    kwargs = factory.built[0].kwargs
    assert kwargs["base_url"] == "https://gw.example/v1" and kwargs["api_key"] == SECRET
    assert kwargs["default_headers"] == {"X-Team": "payments", "X-Gateway-Token": "gw-token-9876"}


async def test_gateway_with_its_own_auth_header_name_and_a_file_secret(tmp_path: Path) -> None:
    key_file = tmp_path / "key"
    key_file.write_text(SECRET + "\n", encoding="utf-8")
    factory = Factory()
    llm = Llm(
        provider="gateway",
        key_ref=f"file:{key_file}",
        gateway=Gateway(url="https://gw", api_style="openai", auth_header="api-key"),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": factory})
    await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert factory.built[0].kwargs["default_headers"] == {"api-key": SECRET}


async def test_gateway_auth_prefix_is_configurable() -> None:
    factory = Factory()
    llm = Llm(
        provider="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(url="https://gw", api_style="openai", auth_header="X-Auth", auth_prefix="Token "),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": factory})
    await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert factory.built[0].kwargs["default_headers"] == {"X-Auth": "Token " + SECRET}


async def test_anthropic_style_gateway_and_the_old_route_keep_working() -> None:
    factory = Factory()
    old = Llm(
        route="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(url="https://gw", headers={"X-Token": "env:TEST_GW_TOKEN", "X-Plain": "v"}),
    )
    model = build_model(settings(old), chat_factories={"anthropic-gateway": factory})
    await model.complete(model="claude-sonnet-5-5", purpose="answer", system="s", user="u")
    kwargs = factory.built[0].kwargs
    assert kwargs["base_url"] == "https://gw" and kwargs["api_key"] == SECRET
    assert kwargs["default_headers"] == {"X-Token": "gw-token-9876", "X-Plain": "v"}
    assert kwargs["max_tokens"] == 4096


async def test_a_gateway_may_carry_its_credential_in_a_header_only() -> None:
    factory = Factory()
    llm = Llm(
        provider="gateway",
        gateway=Gateway(url="https://gw", api_style="anthropic", headers={"x-api-key": "env:TEST_GW_TOKEN"}),
    )
    model = build_model(settings(llm), chat_factories={"anthropic-gateway": factory})
    await model.complete(model="claude-sonnet-5-5", purpose="answer", system="s", user="u")
    assert factory.built[0].kwargs["default_headers"] == {"x-api-key": "gw-token-9876"}


async def test_direct_anthropic_ignores_gateway_headers() -> None:
    factory = Factory()
    llm = Llm(key_ref="env:TEST_LLM_KEY", gateway=Gateway(url="https://gw", headers={"X-A": "b"}))
    model = build_model(settings(llm), chat_factories={"anthropic": factory})
    await model.complete(model="claude-sonnet-5-5", purpose="answer", system="s", user="u")
    assert "base_url" not in factory.built[0].kwargs and "default_headers" not in factory.built[0].kwargs


# --- header secrets: resolved at call time, never leaked -------------------------------------------------------


def test_header_values_resolve_env_and_file_references_and_pass_plain_values(tmp_path: Path) -> None:
    f = tmp_path / "h"
    f.write_text("from-file\n", encoding="utf-8")
    headers, secrets = resolve_headers(
        {"A": "env:TEST_GW_TOKEN", "B": f"file:{f}", "C": "plain"}, resolve_secret
    )
    assert headers == {"A": "gw-token-9876", "B": "from-file", "C": "plain"}
    assert sorted(secrets) == ["from-file", "gw-token-9876"]  # plain values are not secrets


def test_header_secrets_are_read_at_call_time_not_cached(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TEST_GW_TOKEN", "first")
    assert resolve_headers({"A": "env:TEST_GW_TOKEN"}, resolve_secret)[0] == {"A": "first"}
    monkeypatch.setenv("TEST_GW_TOKEN", "second")
    assert resolve_headers({"A": "env:TEST_GW_TOKEN"}, resolve_secret)[0] == {"A": "second"}


def test_an_unresolvable_header_names_the_header_and_the_reference_only() -> None:
    with pytest.raises(ModelError) as info:
        resolve_headers({"X-Gateway-Token": "env:NOT_SET_ANYWHERE"}, resolve_secret)
    assert "X-Gateway-Token" in str(info.value) and "env:NOT_SET_ANYWHERE" in str(info.value)


def test_redact_replaces_every_secret_value() -> None:
    assert redact(f"401 for key {SECRET} and gw-token-9876", [SECRET, "gw-token-9876"]) == (
        "401 for key [redacted] and [redacted]"
    )
    assert redact("nothing here", []) == "nothing here"


async def test_a_header_that_cannot_be_resolved_fails_the_call_with_a_clear_reason() -> None:
    factory = Factory()
    llm = Llm(
        provider="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(url="https://gw", api_style="openai", headers={"X-Token": "env:MISSING_HEADER_VAR"}),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": factory})
    with pytest.raises(ModelError, match=r"gateway header X-Token.*env:MISSING_HEADER_VAR"):
        await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert factory.built == []  # nothing was sent


async def test_a_provider_error_that_echoes_a_secret_is_redacted() -> None:
    factory = Factory(RuntimeError(f"401 bad key {SECRET}, token gw-token-9876"))
    llm = Llm(
        provider="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(url="https://gw", api_style="openai", headers={"X-Token": "env:TEST_GW_TOKEN"}),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": factory})
    with pytest.raises(ModelError) as info:
        await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert SECRET not in str(info.value) and "gw-token-9876" not in str(info.value)
    assert "[redacted]" in str(info.value)


async def test_a_missing_provider_library_names_the_extra() -> None:
    def no_library(kwargs: dict[str, Any]) -> Any:
        raise ImportError("no module")

    llm = Llm(provider="openai", key_ref="env:TEST_LLM_KEY")
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai": no_library})
    with pytest.raises(ModelError, match="--extra openai"):
        await model.complete(model="gpt-x", purpose="answer", system="s", user="u")


# --- missing configuration -------------------------------------------------------------------------------------


def test_a_non_anthropic_provider_requires_models_and_pricing() -> None:
    cfg = settings(Llm(provider="openai", key_ref="env:TEST_LLM_KEY")).agent
    problems = config_problems(cfg)
    for role in ("orchestrator", "log", "trace", "health"):
        assert any(f"agent.models.{role}" in p and "openai" in p for p in problems)
    assert any("agent.pricing" in p for p in problems)


def test_pricing_must_cover_every_configured_model() -> None:
    cfg = settings(
        Llm(provider="google", key_ref="env:TEST_LLM_KEY"), MODELS, {"gpt-x": Price(input=1, output=1)}
    ).agent
    problems = config_problems(cfg)
    assert problems == ["agent.pricing.gpt-x-mini is required: no price for the model agent.models uses"]


def test_a_complete_config_has_no_problems_and_anthropic_keeps_its_defaults() -> None:
    assert config_problems(settings(Llm(provider="openai", key_ref="env:K"), MODELS, PRICING).agent) == []
    assert config_problems(Settings().agent) == []
    anthropic_gw = Llm(provider="gateway", gateway=Gateway(url="https://gw", api_style="anthropic"))
    assert config_problems(settings(anthropic_gw).agent) == []


async def test_missing_models_fail_the_run_with_the_message_not_a_guess() -> None:
    model = build_model(settings(Llm(provider="openai", key_ref="env:TEST_LLM_KEY")))
    assert isinstance(model, NoModel)
    with pytest.raises(ModelError, match="agent.models.orchestrator is required"):
        await model.complete(model="x", purpose="answer", system="", user="")


def test_models_and_pricing_set_in_a_file_and_the_provider_in_the_environment(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    yml = tmp_path / "application.yml"
    yml.write_text(
        "agent:\n"
        "  models: {orchestrator: gpt-x, log: gpt-x-mini, trace: gpt-x-mini, health: gpt-x-mini}\n"
        "  pricing:\n"
        "    gpt-x: {input: 2.0, output: 8.0}\n"
        "    gpt-x-mini: {input: 0.5, output: 2.0}\n",
        encoding="utf-8",
    )
    monkeypatch.setenv("FLOWARK_AGENT__LLM__PROVIDER", "openai")
    monkeypatch.setenv("FLOWARK_AGENT__LLM__OPENAI__ORGANIZATION", "org-9")
    cfg = load_settings(yml).agent
    assert cfg.llm.provider == "openai" and cfg.llm.openai.organization == "org-9"
    assert config_problems(cfg) == []


def test_an_environment_models_alone_do_not_count_as_complete(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("FLOWARK_AGENT__LLM__PROVIDER", "openai")
    monkeypatch.setenv("FLOWARK_AGENT__MODELS__ORCHESTRATOR", "gpt-x")
    problems = config_problems(load_settings().agent)
    assert not any("models.orchestrator" in p for p in problems)
    assert any("models.log" in p for p in problems)


# --- usage and cost, per client --------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("llm", "client", "model_id", "pricing", "cost"),
    [
        (Llm(provider="openai", key_ref="env:TEST_LLM_KEY"), "openai", "gpt-x", PRICING, 0.00048),
        (
            Llm(provider="google", key_ref="env:TEST_LLM_KEY"),
            "google",
            "gpt-x-mini",
            PRICING,
            0.00012,
        ),
        (
            Llm(
                provider="gateway",
                key_ref="env:TEST_LLM_KEY",
                gateway=Gateway(url="https://gw", api_style="openai"),
            ),
            "openai-gateway",
            "gpt-x",
            PRICING,
            0.00048,
        ),
        (
            Llm(
                provider="gateway",
                key_ref="env:TEST_LLM_KEY",
                gateway=Gateway(url="https://gw", api_style="anthropic"),
            ),
            "anthropic-gateway",
            "claude-sonnet-5-5",
            None,
            (120 * 3.0 + 30 * 15.0) / 1_000_000,
        ),
        (
            Llm(key_ref="env:TEST_LLM_KEY"),
            "anthropic",
            "claude-haiku-5-5",
            None,
            (120 * 1.0 + 30 * 5.0) / 1e6,
        ),
    ],
)
async def test_each_client_reports_usage_and_the_price_list_cost(
    llm: Llm, client: str, model_id: str, pricing: dict[str, Price] | None, cost: float
) -> None:
    models = None if client.startswith("anthropic") else MODELS
    s = settings(llm, models, pricing)
    model = build_model(s, chat_factories={client: Factory()})
    reply = await model.complete(model=model_id, purpose="answer", system="s", user="u")
    assert (reply.text, reply.tokens_in, reply.tokens_out) == ("the answer", 120, 30)
    got, source = cost_for(reply, model_id, s.agent.pricing)
    assert source == "price_list" and got == pytest.approx(cost)


async def test_text_parts_and_missing_usage_are_handled() -> None:
    message = FakeMessage(
        content=[{"type": "text", "text": "ab"}, "cd", {"type": "other"}], usage_metadata={}
    )
    llm = Llm(provider="openai", key_ref="env:TEST_LLM_KEY")
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai": Factory(message)})
    reply = await model.complete(model="gpt-x", purpose="answer", system="s", user="u")
    assert (reply.text, reply.tokens_in, reply.tokens_out) == ("abcd", 0, 0)


# --- the fallback path -----------------------------------------------------------------------------------------


async def test_a_failing_client_ends_the_run_in_the_fallback_without_the_secret() -> None:
    factory = Factory(RuntimeError(f"upstream said 500 for {SECRET}"))
    llm = Llm(provider="openai", key_ref="env:TEST_LLM_KEY")
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai": factory})
    app, _ = make_app(CASE, model=model)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/runs", json=body(CASE))
    events = parse_sse(response.text)
    assert (
        events[-1][0] == "fallback" and events[-1][1]["data"]["message"] == "AI query failed, check directly"
    )
    assert "answer" not in [n for n, _ in events]
    assert SECRET not in response.text and factory.built


async def test_an_unresolvable_header_ends_the_run_in_the_fallback_with_a_clear_reason() -> None:
    llm = Llm(
        provider="gateway",
        key_ref="env:TEST_LLM_KEY",
        gateway=Gateway(url="https://gw", api_style="openai", headers={"X-Token": "env:MISSING_HEADER_VAR"}),
    )
    model = build_model(settings(llm, MODELS, PRICING), chat_factories={"openai-gateway": Factory()})
    app, _ = make_app(CASE, model=model)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/runs", json=body(CASE))
    events = parse_sse(response.text)
    assert events[-1][0] == "fallback"
    trail = parse_sse(response.text, trail=True)[-1][1]["data"]
    assert trail["status"] == "failed"
    assert "gateway header X-Token" in response.text and "env:MISSING_HEADER_VAR" in response.text


def test_default_model_factory_uses_the_selection() -> None:
    from flowark_agent.runs import default_model_factory  # noqa: PLC0415

    assert isinstance(default_model_factory(Settings()), NoModel)
