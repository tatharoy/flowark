"""Agent-service configuration (`agent.*`, design section 12).

Every key has a default: the values Flowark's evaluation set tested. Override with environment variables
(`FLOWARK_AGENT__MODELS__ORCHESTRATOR=...`, nested delimiter `__`) or an `application.yml` (path in
`FLOWARK_AGENT_CONFIG`, default `./application.yml` when it exists). Secrets are only ever *references*
(`agent.llm.key-ref`), never values.
"""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any, Literal

import yaml
from pydantic import BaseModel, Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Models(BaseModel):
    orchestrator: str = "claude-sonnet-5-5"
    log: str = "claude-haiku-5-5"
    trace: str = "claude-haiku-5-5"
    health: str = "claude-haiku-5-5"


class AgentLimits(BaseModel):
    max_turns: int
    max_tokens: int


class Limits(BaseModel):
    orchestrator: AgentLimits = AgentLimits(max_turns=12, max_tokens=60_000)
    subagent: AgentLimits = AgentLimits(max_turns=6, max_tokens=20_000)


class Retries(BaseModel):
    max: int = 2
    backoff: Literal["exponential"] = "exponential"
    backoff_base_seconds: float = 1.0


class Concurrency(BaseModel):
    per_tool: int | None = None  # None: the connector's own cap


class CircuitBreaker(BaseModel):
    """Consecutive failed calls (after retries) before a tool is skipped for the rest of the run."""

    failures: int = 2


class Logging(BaseModel):
    level: Literal["off", "metadata", "full"] = "full"


class Gateway(BaseModel):
    """A company AI gateway. `headers` values may be secret references (`env:NAME`, `file:/path`), read at call time.
    `auth_header` is the header that carries the key (`llm.key_ref`): default `Authorization` with the prefix `Bearer `
    for an OpenAI-style gateway, `x-api-key` with no prefix for an Anthropic-style one."""

    url: str | None = None
    api_style: Literal["openai", "anthropic", "bedrock"] | None = None
    headers: dict[str, str] = Field(default_factory=dict)
    auth_header: str | None = None
    auth_prefix: str | None = None


class OpenAiSettings(BaseModel):
    """Optional OpenAI account scoping, sent as the `OpenAI-Organization` and `OpenAI-Project` headers."""

    organization: str | None = None
    project: str | None = None


class GoogleSettings(BaseModel):
    """Google: the Gemini API (key in `llm.key_ref`) or Vertex AI (project, region, a service-account file)."""

    vertex: bool = False
    project: str | None = None
    region: str | None = None
    credentials_file: str | None = None  # a path; without it Vertex uses the platform's default credentials


class Llm(BaseModel):
    route: Literal["direct", "gateway"] = "direct"
    provider: Literal["anthropic", "openai", "google", "gateway"] = "anthropic"
    gateway: Gateway = Gateway()
    key_ref: str | None = None  # secret reference, never the key
    openai: OpenAiSettings = OpenAiSettings()
    google: GoogleSettings = GoogleSettings()


class Dynatrace(BaseModel):
    """How the Dynatrace CLI (`dtctl`) is run. The token is never here: it comes from the connector's secret reference."""

    enabled: bool = True
    binary: str = "dtctl"  # pinned in the image; a path or a name on PATH
    environment_url: str | None = None  # https://<id>.apps.dynatrace.com, passed as DT_ENVIRONMENT_URL
    config_file: str | None = (
        None  # a `dtctl config init` file with ${DT_...} placeholders and safety level readonly
    )
    timeout_seconds: float = 20.0
    max_rows: int = 50


class Datadog(BaseModel):
    """How the Datadog CLI (`pup`) is run. Neither key is here: the API key comes from the connector's secret reference and
    the app key (a service account's, with read scopes only) from `app_key_ref`."""

    enabled: bool = True
    binary: str = "pup"  # pinned in the image; a path or a name on PATH
    site: str = "datadoghq.com"  # your Datadog site: datadoghq.com, datadoghq.eu, us3.datadoghq.com ...
    app_key_ref: str = "env:FLOWARK_DD_APP_KEY"
    timeout_seconds: float = 20.0
    max_rows: int = 50


class Splunk(BaseModel):
    """How the Splunk CLI (`splunkctl`) is run. The token is never here: it comes from the connector's secret reference."""

    enabled: bool = True
    binary: str = "splunkctl"  # pinned in the image; a path or a name on PATH
    url: str | None = None  # the management address, https://<host>:8089, passed as SPLUNKCTL_HOST
    insecure: bool = (
        False  # skip TLS verification: only for a self-signed certificate (splunkctl has no CA option)
    )
    timeout_seconds: float = 25.0
    max_rows: int = 50


class Subagents(BaseModel):
    """How the log, trace and health subagents judge what the tools returned. `rules` (default): in code, no model call, no
    tokens (the dtctl reads need no AI). `model`: a small model judges each system (kept for experiments)."""

    judge: Literal["rules", "model"] = "rules"


class Clarify(BaseModel):
    """The clarifying questions of a run: the orchestrator asks the user when it cannot turn the question into queries, one
    question at a time, each with buttons; `max` is the most it may ask in one run (then it states its assumptions)."""

    max: int = Field(default=4, ge=1, le=8)


class Price(BaseModel):
    input: float  # per million tokens
    output: float


def _default_pricing() -> dict[str, Price]:
    return {
        "claude-sonnet-5-5": Price(input=3.0, output=15.0),
        "claude-haiku-5-5": Price(input=1.0, output=5.0),
    }


class AgentConfig(BaseModel):
    models: Models = Models()
    limits: Limits = Limits()
    retries: Retries = Retries()
    concurrency: Concurrency = Concurrency()
    circuit_breaker: CircuitBreaker = CircuitBreaker()
    logging: Logging = Logging()
    llm: Llm = Llm()
    pricing: dict[str, Price] = Field(default_factory=_default_pricing)
    dynatrace: Dynatrace = Dynatrace()
    datadog: Datadog = Datadog()
    splunk: Splunk = Splunk()
    subagents: Subagents = Subagents()
    clarify: Clarify = Clarify()


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="FLOWARK_", env_nested_delimiter="__", extra="ignore")

    agent: AgentConfig = AgentConfig()


_FREE_KEYS = {"pricing", "headers"}  # the keys below these are names (models, HTTP headers), not settings


def _kebab_to_snake(value: Any) -> Any:
    if isinstance(value, dict):
        return {
            str(k).replace("-", "_"): v if str(k) in _FREE_KEYS else _kebab_to_snake(v)
            for k, v in value.items()
        }
    return value


def load_settings(yaml_path: str | os.PathLike[str] | None = None) -> Settings:
    """Defaults, then application.yml (kebab-case keys as in the design), then environment variables."""
    candidate = yaml_path or os.environ.get("FLOWARK_AGENT_CONFIG") or "application.yml"
    file_values: dict[str, Any] = {}
    path = Path(candidate)
    if path.is_file():
        loaded = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        file_values = _kebab_to_snake(loaded)
        logging_section = file_values.get("agent", {}).get("logging")
        if isinstance(logging_section, dict) and logging_section.get("level") is False:
            logging_section["level"] = "off"  # YAML 1.1 reads an unquoted off as false
    env = Settings()
    if not file_values:
        return env
    # environment variables win over the file. Merge the raw values (not full dumps) so that what was set
    # explicitly stays known: non-Anthropic providers require explicitly set models and prices.
    from_env = env.agent.model_dump(exclude_unset=True)
    return Settings(agent=AgentConfig.model_validate(_deep_merge(file_values.get("agent", {}), from_env)))


def _deep_merge(base: dict[str, Any], top: dict[str, Any]) -> dict[str, Any]:
    out = dict(base)
    for key, value in top.items():
        if isinstance(value, dict) and isinstance(out.get(key), dict):
            out[key] = _deep_merge(out[key], value)
        else:
            out[key] = value
    return out
