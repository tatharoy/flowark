# CLAUDE.md — flowark-agent

Python 3.12 service (FastAPI + LangGraph, managed with `uv`) that answers natural-language Investigate questions. The Java API is the front door:
it signs a short-lived run token, calls `POST /v1/runs` here and relays the SSE events. This service has **no database and no user-facing port**,
reads Flowark data only through the API's callback endpoints, and is **read-only** toward every tool. Design: `docs/design/ai-agents.md`
(sections 3, 4, 5, 6, 10, 11, 12). Contracts: `docs/schema/agents/` (JSON Schema draft 2020-12, `flowark/v1`).

## Layout (`src/flowark_agent`)

- `contracts/` — Pydantic models **generated** from `docs/schema/agents/*.schema.json` (`uv run python scripts/generate_contracts.py`, committed;
  `tests/test_contracts.py` fails when stale). Never edit by hand; change the schema, regenerate.
- `config.py` — `agent.*` settings with the design's tested defaults; env `FLOWARK_AGENT__MODELS__ORCHESTRATOR=...`, optional `application.yml`.
- `graph.py` — orchestrator graph: scope → focus (≤ 1 clarification, a LangGraph `interrupt`) → resolve → plan → `Send` fan-out per wave → externals → answer.
- `subagents.py` — log / trace / health steps: code runs the reads and reduces output (`reduce.py`), the model only judges; retry once, then `unknown`.
- `context.py` — run context, turn/token budgets, the validated model call (`structured`), `EventSink` (validates every event, drops invalid ones).
- `adapters/` — `VendorAdapter` ABC, `AdapterHub` (read-only allowlist, reads/time budget, concurrency, retries, circuit breaker), `FakeAdapter`,
  `ReplayAdapter`, `cli.py` (`SubprocessCliRunner`: no shell, query on stdin, timeout, clean env), `dynatrace.py` (M2: `dtctl query`/`get dashboard`, DQL templates, error mapping, read-only allowlist), `build_registry(settings)` (real adapters; `default_registry()` stays empty). The hub binds the run's connector to a `ConnectorAware` adapter, so its secret reference is used at call time.
- `secrets.py` — secret references (`env:NAME`, `file:/path`); Vault and the cloud stores are further schemes later.
- `llm/` — `ChatModel` seam, `FakeModel` (tests/evals), price list cost; `anthropic_model.py` is imported lazily and never in tests.
- `flowark_tools.py` — httpx client for `POST {callbackBaseUrl}/api/v1/internal/agent-tools/{tool}` (bearer run token).
- `pulse.py` — Flow Pulse fixed graph. `runs.py`/`app.py` — sessions and HTTP. `runlog.py` — JSON log lines. `masking.py` — PII masking.
- `harness.py` — offline run harness used by tests and evals. `evals/` — golden cases with recorded tool outputs (`evals/cases/*.json`).

## Rules

- Never write to a tool; never store a token (only secret references); never log or send unmasked tool output to a model; log/tool text goes into
  `<data>` blocks and is never an instruction.
- Models plan, judge and summarise; Flowark's dialect queries are run as they are. Every model reply is parsed into a typed model; invalid → retry once → `unknown`.
- Limits: orchestrator 12 turns/60k tokens, subagent 6/20k (config), reads and time per run (request), retries 2 with backoff, circuit breaker after 2 failed calls.
- Contract changes are additive inside `flowark/v1`; add a golden fixture to `docs/schema/agents/examples` (manifest) for every new type.

## Commands

```powershell
uv sync
uv run ruff check . ; uv run ruff format --check . ; uv run mypy src
uv run pytest                      # unit + contract + offline evals, 80% coverage floor
uv run python scripts/generate_contracts.py
uv run uvicorn flowark_agent.app:create_app --factory --port 8090
FLOWARK_AGENT_EVAL_LIVE=1 uv run --extra anthropic python -m evals.run_live   # optional, real model, never CI
```

No `docker` runs are part of M1; the Dockerfile builds from the repo root (`docker build -f apps/flowark-agent/Dockerfile .`).

## Dynatrace (M2)

- Config `agent.dynatrace.*` (`binary`, `environment-url`, `config-file`, `timeout-seconds`, `max-rows`); the token is the connector's `secretRef`, passed to `dtctl` as `DT_API_TOKEN` (platform token, read scopes only: `storage:logs:read`, `storage:spans:read`, `storage:events:read`, `storage:entities:read`, `document:documents:read`). `config-file` is a `dtctl config init` file with `${DT_ENVIRONMENT_URL}`/`${DT_API_TOKEN}` placeholders and safety level `readonly`.
- Flowark's DQL runs as it is on stdin; trace, problems and service-health use fixed templates marked UNVERIFIED in `adapters/dynatrace.py` (field names, `dt.davis.problems`, dashboard tile shape): confirm them in the live test against a real tenant. `dtctl` documents no problems command, so problems go through DQL.
- Not done yet: the MCP transport for Dynatrace, a Vault/cloud secret resolver, an OAuth client-credentials flow, and the Windows binary.
