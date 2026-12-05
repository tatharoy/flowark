"""Which model client a configuration selects, what is missing from it, and the client itself.

`llm.provider` (`anthropic`, `openai`, `google`, `gateway`) and `llm.gateway.api_style` (`openai`, `anthropic`; `bedrock` is not
supported yet) choose the client. Anthropic stays the default; every earlier key keeps its meaning.
"""

from __future__ import annotations

from ..config import AgentConfig, Llm, Settings
from ..secrets import SecretResolver, resolve_secret
from .base import ChatModel, ModelError, NoModel
from .chat import ChatFactory

CLIENTS = ("anthropic", "openai", "google", "anthropic-gateway", "openai-gateway")
ROLES = ("orchestrator", "log", "trace", "health")


def select_client(llm: Llm) -> str:
    """One of CLIENTS. Raises ModelError for a combination that cannot work."""
    gw = llm.gateway
    if llm.provider == "gateway":
        if gw.api_style is None:
            raise ModelError("agent.llm.gateway.api-style is required when agent.llm.provider is gateway")
    elif llm.route != "gateway" or not gw.url:
        return llm.provider  # direct (a route without a gateway address goes direct, as it always did)
    if llm.provider == "google":
        raise ModelError(
            "agent.llm.route gateway is not supported with provider google; use provider gateway"
        )
    style = gw.api_style or llm.provider
    if style == "bedrock":
        raise ModelError("agent.llm.gateway.api-style bedrock is not supported yet; use openai or anthropic")
    return f"{style}-gateway"


def config_problems(config: AgentConfig) -> list[str]:
    """What the configuration lacks for its provider. Models and prices are never guessed for non-Anthropic services."""
    llm = config.llm
    try:
        client = select_client(llm)
    except ModelError as exc:
        return [str(exc)]
    problems: list[str] = []
    if client.endswith("-gateway") and not llm.gateway.url:
        problems.append("agent.llm.gateway.url is required")
    if client == "google" and llm.google.vertex:
        if not llm.google.project:
            problems.append("agent.llm.google.project is required for Vertex AI")
        if not llm.google.region:
            problems.append("agent.llm.google.region is required for Vertex AI")
    if client.startswith("anthropic"):
        return problems
    label = llm.provider if llm.provider != "gateway" else f"gateway ({client})"
    explicit = config.models.model_fields_set
    for role in ROLES:
        if role not in explicit:
            problems.append(f"agent.models.{role} is required when agent.llm.provider is {label}")
    if "pricing" not in config.model_fields_set:
        problems.append("agent.pricing is required when agent.llm.provider is " + label)
    else:
        used = [getattr(config.models, role) for role in ROLES if role in explicit]
        for name in dict.fromkeys(used):
            if name not in config.pricing:
                problems.append(f"agent.pricing.{name} is required: no price for the model agent.models uses")
    return problems


def build_model(
    settings: Settings,
    *,
    resolver: SecretResolver = resolve_secret,
    chat_factories: dict[str, ChatFactory] | None = None,
) -> ChatModel:
    """The configured client, or a `NoModel` that fails every call with the reason (so runs fall back to links)."""
    config = settings.agent
    llm = config.llm
    try:
        client = select_client(llm)
    except ModelError as exc:
        return NoModel(str(exc))
    problems = config_problems(config)
    if problems:
        return NoModel("; ".join(problems))
    needs_key = client in ("anthropic", "openai") or (client == "google" and not llm.google.vertex)
    if client.endswith("-gateway"):  # the key may travel in a header instead of the key reference
        needs_key = not llm.gateway.headers
    if needs_key and not llm.key_ref:
        return NoModel("no model is configured (agent.llm.key-ref)")
    factory = (chat_factories or {}).get(client)
    gateway = client.endswith("-gateway")
    if client.startswith("openai"):
        from .openai_model import OpenAIModel  # noqa: PLC0415

        return OpenAIModel(llm, gateway=gateway, resolver=resolver, chat_factory=factory)
    if client == "google":
        from .google_model import GoogleModel  # noqa: PLC0415

        return GoogleModel(llm, resolver=resolver, chat_factory=factory)
    from .anthropic_model import AnthropicModel  # noqa: PLC0415

    return AnthropicModel(llm, gateway=gateway, resolver=resolver, chat_factory=factory)
