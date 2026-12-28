# CLAUDE.md — flowark-agent

Python 3.12 service (FastAPI + LangGraph, managed with `uv`) that answers natural-language Investigate questions. The Java API is the front door:
it signs a short-lived run token, calls `POST /v1/runs` here and relays the SSE events. This service has **no database and no user-facing port**,
reads Flowark data only through the API's callback endpoints, and is **read-only** toward every tool. Design: `docs/design/ai-agents.md`
(sections 3, 4, 5, 6, 10, 11, 12). Contracts: `docs/schema/agents/` (JSON Schema draft 2020-12, `flowark/v1`).

**Scope of Flowark 1.0.0:** real adapters exist only for Dynatrace, Datadog and Splunk (experimental, `splunkctl` is not GA); Grafana and every other tool tested with ShopFlark cannot use AI agents in 1.0.0 (links only). See `docs/decisions.md`.

## Layout (`src/flowark_agent`)

- `contracts/` — Pydantic models **generated** from `docs/schema/agents/*.schema.json` (`uv run python scripts/generate_contracts.py`, committed;
  `tests/test_contracts.py` fails when stale). Never edit by hand; change the schema, regenerate.
- `config.py` — `agent.*` settings with the design's tested defaults; env `FLOWARK_AGENT__MODELS__ORCHESTRATOR=...`, optional `application.yml`.
- `graph.py` — orchestrator graph: scope → focus (clarifying questions in a loop, see M2h; a LangGraph `interrupt` each) → resolve → plan → `Send` fan-out per wave → externals → answer.
- `subagents.py` — log / trace / health steps: code runs the reads and reduces output (`reduce.py`, `reduce_signals.py`) and, by default, **judges it in code** (`rules.py`, `agent.subagents.judge: rules`): no model call, no tokens. `judge: model` keeps the old path (a small model judges each system, retry once, then `unknown`) for experiments.
- `rules.py` — the rules: what is a failing log line, one-line verdicts for logs, trace and health, the external calls named in a caller's logs, the count lines.
- `context.py` — run context, turn/token budgets, the validated model call (`structured`), `EventSink` (validates every event, drops invalid ones).
- `adapters/` — `VendorAdapter` ABC, `AdapterHub` (read-only allowlist, reads/time budget, concurrency, retries, circuit breaker), `FakeAdapter`,
  `ReplayAdapter`, `cli.py` (`SubprocessCliRunner`: no shell, query on stdin, timeout, clean env), `dynatrace.py` (M2: `dtctl query`/`get dashboard`, DQL templates, error mapping, read-only allowlist), `build_registry(settings)` (real adapters; `default_registry()` stays empty). The hub binds the run's connector to a `ConnectorAware` adapter, so its secret reference is used at call time.
- `secrets.py` — secret references (`env:NAME`, `file:/path`); Vault and the cloud stores are further schemes later.
- `llm/` — `ChatModel` seam, `FakeModel` (tests/evals), `NoModel`, price list cost. Real clients, all lazy and never imported in tests (a fake `chat_factory` stands in): `anthropic_model.py`, `openai_model.py`, `google_model.py` on the shared `chat.py` (`ChatClient`), `headers.py` (secret references in gateway headers, `redact`) and `factory.py` (`select_client`, `config_problems`, `build_model`). See "AI services beyond Anthropic" below.
- `flowark_tools.py` — httpx client for `POST {callbackBaseUrl}/api/v1/internal/agent-tools/{tool}` (bearer run token).
- `pulse.py` — Flow Pulse fixed graph. `runs.py`/`app.py` — sessions and HTTP. `runlog.py` — JSON log lines. `masking.py` — PII masking.
- `harness.py` — offline run harness used by tests and evals. `evals/` — golden cases with recorded tool outputs (`evals/cases/*.json`).

## Rules

- Never write to a tool; never store a token (only secret references); never log or send unmasked tool output to a model; log/tool text goes into
  `<data>` blocks and is never an instruction.
- Models plan and summarise (the orchestrator: `focus`, `plan`, `answer`); the dtctl reads and their judgement need no AI; Flowark's dialect queries are run as they are. Every model reply is parsed into a typed model; invalid → retry once → `unknown`.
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

- Config `agent.dynatrace.*` (`binary`, `environment-url`, `config-file`, `timeout-seconds`, `max-rows`); the token is the connector's `secretRef`, passed to `dtctl` as `DT_API_TOKEN` (platform token, read scopes only: `storage:logs:read`, `storage:spans:read`, `storage:events:read`, `storage:entities:read`, `document:documents:read`, `storage:metrics:read` for metric panels). Full table of scopes per read: `docs/design/ai-agents.md` "Access each read needs". `config-file` is a `dtctl config init` file with `${DT_ENVIRONMENT_URL}`/`${DT_API_TOKEN}` placeholders and safety level `readonly`.
- `dtctl query` always gets `--spill=never`: above 50 KB it otherwise writes the rows to a file and answers with its path, which read as "no records" for any busy system (found on a trial tenant).
- Flowark's DQL runs as it is on stdin; trace, problems and service-health use fixed templates marked UNVERIFIED in `adapters/dynatrace.py` (field names, `dt.davis.problems`, dashboard tile shape): confirm them in the live test against a real tenant. `dtctl` documents no problems command, so problems go through DQL.
- Not done yet: a Vault/cloud secret resolver, an OAuth client-credentials flow, and the Windows binary.

### Probe, subagents and tests (M2c)

- **Attributes assistant** (`attributes_assist.py`, `POST /v1/attributes/assist`, contract `attributes.schema.json`): one stateless turn, one call to `models.log` (purpose `attributes`), JSON answer with `understood` plus a `question` or a `proposal`; retried once when not valid JSON; at most 3 questions (then a question is not passed on and the prompt asks for a proposal); changes on ids, environments or tools not in the request are dropped; a value proposed for some environments only is turned into a question in code (`_missing_environments`: "What is <field> on <platform> in <envs>? I found ..."), unless a question about that field was asked already; a question that repeats an answered one (word overlap >= 0.5, `_repeats`) is sent back once with "propose now"; the prompt keeps a field on each system when the stored fields show it differs per system (one namespace per application); the sample and answers go in `<data>` blocks; `NoModel` -> `error.code: no_model`. No tool read. Tests `test_attributes_assist.py`.
- **A test read with a `query`** (Attributes & Tools, Check all systems): `ConnectorTestRequest.query` makes `probe_connector` run `search_logs` with that text and `maxRows` 1 in place of the vendor's probe; the answer says "the search found N records" or "found nothing" and carries `matches` (the tool's count). It needs `search_logs` in the connection's capabilities. Counts only: no record leaves.
- **`POST /v1/connectors/test`** (`connector_test.py`, contract `ConnectorTestRequest`/`ConnectorTestResult` in `adapter.schema.json`): one probe
  read through the `AdapterHub` (allowlist, retries, breaker, secret resolution), never a 500, never a secret (a value the connector's secret
  reference resolves to is replaced by `***` in an error text). The adapter declares its `probes` (operation -> request fields): Dynatrace
  `fetch logs | limit 1` (search_logs, run_panel_query) and `list_problems`; the probe uses the first of search_logs, run_panel_query,
  list_problems that the connector offers. Unknown vendor: `ok: false`, `no adapter for vendor X`. Window default: the last 15 minutes.
- **Log agent**: `search_logs` with Flowark's query as it is; trace ids found in the rows (`trace_id`, `dt.trace_id`, `trace.id`, `traceId`) are kept
  for the trace agent. **Trace agent** (`subagents._collect_trace`): the identifier when it is a 32-hex trace id, else a trace id an earlier log
  step found, else one `search_logs` read of its own; then `get_trace`, reduced by `reduce_signals.reduce_spans` (spans per service, slow and failed
  spans, where the request stopped; durations as given, no unit assumed). No trace id: finding `unknown` with a clear note, no model call. No
  `get_trace` tool: `not_checked`, no log read spent. **Health agent** (`_collect_health`): the system's context (`get_system_context`, cached per
  run) gives the service name (field `service`, `service.name`, ...) and its dashboards (`ref`, else parsed from the URL: Dynatrace document id,
  Grafana uid); reads `list_problems`, `service_health`, `get_dashboard` and, per panel (max 3 panels, 2 dashboards), `run_panel_query`, plus the same
  panel a day earlier when it has no threshold and no problem is open. The verdict per panel is computed in code (`judge_panel`): the panel's own
  threshold (Confirmed), an open problem on the service (Confirmed), the baseline (Inferred, value at least 2x the day before), else value and trend
  only. Every adapter call is a read; a reads or time budget that runs out leaves rows `not_checked` or the finding partial (`checkError`
  `budget_reached`).
- **Tests**: `test_signals.py` (reducers, trace and health paths, budgets), `test_connector_test.py` (the endpoint), `test_dynatrace_tiles.py`,
  `test_fake_dtctl.py` and `tests/fake_dtctl.py`: the real `SubprocessCliRunner` + `DynatraceAdapter` + `AdapterHub` through a launcher script that
  stands in for `dtctl` (arguments, the query on stdin, the environment, timeout kills the process tree, auth and rate-limit errors, circuit breaker,
  and one whole `/v1/runs` stream to answer and usage). Golden evals `dynatrace-trace-shows-where-the-request-stopped` and
  `dynatrace-health-dashboard-panel-above-its-threshold`.
- `SubprocessCliRunner` starts the CLI in its own session (POSIX) and kills the whole tree on a timeout (`taskkill /T` on Windows).

### Rules judge, terse rows, scope and diagnostics (M2d)

- **Who calls a model**: only the orchestrator (focus, plan, answer). The log, trace and health subagents judge in code (`agent.subagents.judge: rules`,
  env `FLOWARK_AGENT__SUBAGENTS__JUDGE=model` for the old path), so the usage event shows only the orchestrator and every finding has 0 tokens.
- **Failing log line** (`rules.is_failure`, on the raw line): a task failure indicator; level ERROR/FATAL/CRITICAL/SEVERE; an HTTP status 400-599 (row field or a
  phrase like "answered 409", never a bare "500 x product 3"); an error word (error, exception, failed, timeout, refused, denied, rejected, cannot, unable) unless
  the line says it was fine or the row's level is explicitly INFO/DEBUG/TRACE; WARN only with such a word. No rows: `unknown` "No log lines found."; failures:
  `failed`/`confirmed`; a success indicator: `ok`/`confirmed`; rows without errors: `ok`/`inferred`. Trace: failed span in this system -> `failed`, only elsewhere in the
  trace -> `affected`, none -> `ok`, no spans -> `unknown`. Health: a red panel (its own threshold, an open problem or yesterday's value) or open problems ->
  `affected`; all panels within their thresholds -> `ok`; problems asked for and none -> `ok`/`inferred`; else `unknown`. External systems are named in the caller's lines.
- **One line per row**: `summary` is at most 110 characters ("Order Gateway: Order ORD-9730CF rejected, stock reservation answered 409"), `reason` at most 120,
  evidence is `"N log lines, M errors"` (or `"N spans, M failed"`, `"N panels, M open problems"`) plus up to three cleaned, masked lines. A system seen by several signals keeps the
  finding that decided its status (no merged paragraph). The detailed text belongs to the incident summary (built by the web).
- **Answer**: headline at most 120 characters, cause and impact one short sentence (240), at most 3 follow-ups; clipped in code. `scope` (additive in `Answer`): `{identifier?, workflowId?, systemId?,
  environmentId, window?}` from the resolved focus (hints included), omitted when the question named nothing; it is what the fields form would send for the links.
- **Diagnostics**: each finished step reports `progress` "Payment API: 3 log lines, 2 errors"; when more than half of at least two checked systems returned zero log lines the answer
  adds the assumption "Several systems returned no log lines: their log fields may not carry the identifier." (code, not model).
- **Tests**: `test_rules.py` (rules, config), `test_rules_runs.py` (whole runs: no subagent model call, every log read equals Flowark's query for that system, one-line rows, masking, counts,
  zero-rows note, scope, clipped answer). `test_graph.py` and `test_signals.py` run with `judge: model`. Evals: `invalid-model-output...` and `log-text-is-quoted-data...` use `judge: model`; the
  eval runner checks that no subagent called a model under rules and that rows are one short line.

### Identifier kinds, signals by system type and the verdict (M2e)

Spec: `docs/design/ai-agents.md` 4c, `docs/post-mvp-decisions.md` (Identifier kinds, Systems that do not log, Answer wording), `docs/prd.md` PR-19.

- **Identifier kind** (`identifier.py`): a label (object id or correlation id) decided in code after the `focus` step from the words in the question and the id's shape; it no longer decides
  the query (see M2f below: the first query is `identifierRole: any`).
- **Signals by system type** (`systemkind.py`): database, messaging, storage, cache, cluster and load-balancer types are judged from health only (dashboards, problems, metrics). The plan is
  corrected in code (`_health_for_infrastructure`): their log/trace steps become one health step, and every such system in play has one. With no dashboard the finding is `not_applicable`
  ("No logs for this system. Attach a system dashboard to see its health."), no read, no model call. Unknown types are applications.
- **Verdict** (`graph.verdict_of`): `failed` if any row failed or is affected; `success` if an application is ok and none failed or is affected; else `unclear`. Emitted in `Answer.verdict`. The answer
  prompt gets the verdict; a headline that contradicts it is replaced by one built in code (`Success: no system with logs shows an error (...)`, `Failed at X: ...`, `Could not be confirmed: ...`).
  A success has no cause or impact. Systems that were not read are never described as a problem: the model's lines about them are dropped and one neutral assumption names them.
- **Tests**: `test_identifier.py`, `test_systemkind.py`, `test_m2e.py` (routing, not_applicable, dashboards on a database, verdicts, wording guard, the identifier kind, the single retry) and the evals
  `healthy-order-databases-and-brokers-are-not-applicable` and `identifier-kind-the-other-kind-finds-the-logs` (the runner checks `verdict`, `answer_lacks`, `assumptions_include`, `queries_roles`, `scope_role`, `searched_excludes`).

### Search as typed, follow the chain (M2f)

Spec: `docs/design/ai-agents.md` 4c ("Searching an identifier (revised 2026-12-02 ...)"), `docs/post-mvp-decisions.md` ("Search as typed, follow the chain"), `docs/prd.md` PR-19.

- **Search as typed**: `resolve_node` asks `get_queries` with `identifierRole: "any"` (Flowark builds one query per system: the correlation field OR free text in the log message), so
  `Answer.scope.identifierRole` is `any` too. The classifier in `identifier.py` stays as the label of the id; the old "retry with the other kind" node is gone.
- **Follow the chain** (`graph.follow_node`, `chain.py`): the rows of the log reads are kept per system (`RunContext.log_rows`). When some application systems returned zero lines and some
  rows carry a correlation id, the most frequent one that differs from the typed id is taken (only correlation-named fields: `correlationId`, `correlation_id`, `x-correlation-id`,
  `correlation.id`; and the text forms `corr=<token>`, `correlationId=<token>`, `correlation id: <token>`; token `[A-Za-z0-9._-]{6,64}`; counted once per row; first seen wins a tie).
  One `get_queries` call (`identifierRole: correlation_id`, identifier = that id) serves the systems that found nothing; their log steps run again with the new queries (reads and time
  budgets apply). At most one follow per run, never in mode C, never when no id was found. `Answer.scope.correlationId` carries the id and the assumption reads
  "Followed correlation id X found in <System>'s logs." A system seen twice keeps the finding that decided its status (evidence and sources of the deciding findings only).
- **Nothing found anywhere** (unclear verdict, every application read returned no lines): the headline is built in code: "Could not be confirmed: <id> was searched as a correlation id and in the log text; no system returned lines."
- **Tests**: `test_chain.py` (extraction), `test_follow.py` (one follow, only the empty systems, no follow without an id or with lines everywhere, the typed id never followed, the unclear
  headline), the eval `follow-the-correlation-id-for-systems-that-found-nothing` (runner check `scope_correlation_id`).

### Intents, issues without an identifier, problems, performance, time phrases and the live runner (M2g)

Spec: `docs/design/ai-assist-test-questions.md` (groups A7, B, C, D, E).

- **Confirmed rule**: additive `SubagentTask.successCodes` (ints, from the `successCodes` of every `get_workflow` connection touching the system, incoming or outgoing; `graph._success_codes`).
  An OK log row is `confirmed` when a line matches a success indicator, or carries a success status (`-> 201`, `HTTP 200`, `status=200`, `"status":200`, `answered 200`, or a status field of the row) whose
  code is in `successCodes` (`rules.has_success_status`); with no codes defined it stays `inferred`. The row stays one line ("Order Gateway: 4 log lines, no errors.").
- **Intents** (`intent.py`, decided in code after `focus`; the model's `intent` in the focus reply is only a tie-break hint): trace/span words -> `trace`; slow, slower, slowest, latency, response time ->
  `performance` (with an id: `trace`); no id and open/recent/current/any problems or alerts -> `problems`; an id -> `identifier_outcome`; one system -> `system_issues` (`infra` for a database, broker...);
  one workflow -> `workflow_issues`; nothing named -> `vague`, and when the model did not ask, code asks "Which workflow should I look at?" (needs at least two workflows). The intent travels in the subagent
  state; `Answer` has no new field.
- **No identifier** (`system_issues`, `workflow_issues`): `get_queries` is called with `errorsOnly: true` and no identifier; the plan is built in code (`_steps_for_intent`: logs + health per application system, health
  for infrastructure, only the named system when a system is named); the M2d "mode C: log steps not_checked" guard is skipped for these two intents only. A log row (`rules.judge_error_logs`): error lines found
  -> `failed`/`confirmed` "N error lines; most frequent: <message with every token that holds a digit as #> (k)" (N is the adapter `count`; evidence "k x message", top 3); none -> `ok`/`inferred` "No error lines in the window."
  Count line "N error lines". Success headline fallback: "No errors found in Order Gateway in the last hour."
- **problems**: one `list_problems` read per scoped system (named system, the workflow's application systems, or the product's application systems; at most 8; no `get_queries` call for the whole product);
  row `affected`/`confirmed` "2 open problems, first: <title>" or `ok`/`inferred` "No open problems." (a problem counts for a system when its row names the service).
- **performance**: `service_health` (Dynatrace DQL `fetch spans | filter request.is_root_span == true and in(service.name, ...) | summarize requests, failed, p50 = percentile(duration, 50), p95 = percentile(duration, 95), by: {service.name}`,
  duration in ns, converted to ms in `subagents._perf_of`; UNVERIFIED on a real tenant) now, plus the same window 24 h earlier (one extra read per system, within the budgets). `rules.judge_performance`: failures -> `affected`/`confirmed`;
  p95 at least 2x yesterday's and 100 ms more -> `affected`/`inferred` "p95 840 ms (yesterday 210 ms)"; else `ok`/`inferred` "p95 210 ms, 0 failed of 1,950 requests". "Slowest" questions rank the rows by p95
  (`RunContext.p95_ms`) and the headline is "Slowest: Product API, p95 840 ms.".
- **Time phrases** (`windowphrase.py`, UTC, relative to the end of the run window): yesterday, today, this morning (00:00-12:00, never past now), since HH:MM, last/past N minutes|hours|days, last hour|day|week. The parsed
  window replaces the run window for `get_queries`, every adapter read, `Answer.scope.window` and adds the assumption "Window: yesterday (UTC)" (`RunContext.window`, `graph._window`).
- **Live question runner**: `evals/live_questions.json` (35 questions of the catalog with `expect`) and `evals/run_live_questions.py` (`FLOWARK_API_URL`, `FLOWARK_PRODUCT_ID`, `FLOWARK_ENVIRONMENT_ID`, `FLOWARK_QUESTION_IDS`,
  `FLOWARK_WINDOW_HOURS`, `FLOWARK_ORDER_IDS` = `success_order=...,failed_order=...,stock_order=...,correlation_id=...`): asks `/ask`, then `/investigations` for the answer's scope, prints one block per question and a table
  (verdict, rows with line length, tokens, reads, parity with Manual search, expectations). No model key, never writes, not in CI: `uv run python -m evals.run_live_questions`.
- **Tests**: `test_windowphrase.py`, `test_intent.py`, `test_rules_m2g.py` (confirmed rule, error grouping, problems, performance), `test_m2g_runs.py` (whole runs), `test_live_questions.py` (catalog, parity, expectations on canned events);
  evals `system-issues-errors-in-the-window`, `workflow-issues-all-ok`, `problems-open-on-one-system`, `performance-slowest-system`, `confirmed-by-a-success-status-code` (runner checks `queries_errors_only`, `scope_window`).


### Clarifying questions in a loop (M2h)

Spec: `docs/design/ai-agents.md` section 3, `docs/post-mvp-decisions.md` ("Clarifying questions"), contract `Clarification` (`index`, `max`, `allowText`) and `ClarificationAnswer` (`text`).

- **Loop**: `focus` -> `ask` -> `focus` ... up to `agent.clarify.max` questions per run (default 4, range 1..8, env `FLOWARK_AGENT__CLARIFY__MAX`). Every `clarify` event carries
  `index` (1 for the first), `max` and `allowText: true`, with 2 to 6 buttons; the user answers with a button (`optionId`) or with their own words (`optionId` `other` and `text`, at most 300 characters,
  `POST /v1/runs/{runId}/clarification`; text with another optionId is a 422). `State.qa` keeps every question with the answer, and the focus prompt lists them all.
- **Rules in code** (`graph._admit`, `_apply_answers`): a question that repeats an earlier one (same words, or the same buttons) is dropped; so is one that asks for a workflow or system that is already known.
  A chosen button `workflow-<id>` / `system-<id>` sets the focus; typed text is masked, then a workflow or system name, an id (`ABC-1234`) and a time phrase in it are applied; the words of the answers also feed the intent detection.
  A vague question the model did not ask about is asked in code: which workflow (two or more), then which system.
- **The cap**: when the last allowed question is answered and the question is still unclear, the run goes on with `Assumed <what> because the question stayed unclear.` in the assumptions, or, when
  nothing at all could be understood (intent `vague`), finishes with an `unclear` answer without a read: "I could not tell what to check. Name an order id, a system or a workflow."
- **Harness and runner**: `run_offline(choose=[...])` scripts one answer per question (an option id, `first`, or `text:<words>`); the live runner (`evals/run_live_questions.py`) posts the `answers` of a question in
  `live_questions.json` to `/ask/{runId}/clarification` and keeps reading (without `answers` it stops at the first question).
- **Tests**: `test_clarify_loop.py` (config, loop, cap, duplicates, typed answers, masking), `test_app.py` (several answers in one run, text without `other`), `test_live_questions.py`; evals `clarify-twice-then-answer`, `clarify-cap-reached-unclear`.

### An id alone, one-system scope, baselines, probe noise and slowness with an id (M2h part 2)

Found by the live 35-question run (`docs/design/ai-assist-test-questions.md`).

- **An id with no workflow or system** (Flowark mode B, `graph._discover`): `get_queries` returns the `aggregated` query; it is run once (`stepId` `discover`), its lines are grouped by service
  (`service.name`, `service`, `k8s.deployment.name`, ... or the system's own service name from its context) and mapped to the product's application systems. If exactly one workflow holds all matched systems
  (or the product has one workflow and no line could be mapped) it becomes the scope: `Answer.scope.workflowId`, `get_workflow` and a second `get_queries` (workflow + id, role `any`) run as usual, so the links equal Manual search for it
  and the correlation-id follow works. Otherwise the scope is the id alone and the rows come from the aggregated lines (`RunContext.discovered`, no further read per system). Lines that name no known service are reported
  ("N log lines matched but none could be tied to a system"). A run with a query never ends with 0 reads.
- **One system, one row**: with a system named (and no id) the rows are exactly that system, even when the model named a workflow too; the M2e rule "every infrastructure system in play gets a health step" applies inside a workflow scope only.
  An infrastructure question with no dashboard has one row (Not read), the neutral headline "Kafka Order Events health was not read: no system dashboard is attached." and the verdict `unclear`; with a dashboard the panel verdict (`success` when ok).
- **Comparison is a limitation** (`windowphrase.parse_baseline`, `graph.limit_node`): "than yesterday", "compared to last week", "vs yesterday", "slower than before" end the run before any read with an `unclear` answer: "I cannot compare two time frames. Ask for each time frame on its own and compare the answers." (follow-ups name both time frames). They never replace the run window. "yesterday" as the subject ("errors yesterday") still does.
- **Probe noise**: the Dynatrace `service_health` template leaves out root spans whose `span.name` contains health, actuator, readiness, liveness, /ready, /live, /ping, metrics or favicon (case-insensitive; the short words only as path
  segments so "delivery" and "shipping" stay). Rows read "p95 210 ms of 12 requests (health checks excluded)"; fewer than 5 real requests: ok/inferred "Only N requests in the window; p95 not judged" (failures are still reported). Field names UNVERIFIED on a tenant.
- **Slowness with an id** ("Why was order X slow?", intent `trace` + `FocusOut.slow`): the plan is built in code: a log step per application system, then a trace step that depends on it. The trace is read once (`RunContext.spans`) and each system reports its
  slowest span ("Product API: slowest span POST /reserve 840 ms", durations in ns as the DQL templates give them); the headline is "Slowest: Product API, POST /reserve 840 ms.". With no trace id or no spans the system falls back to the service view
  (performance read) and the answer adds once "No trace spans were found for this order; response times come from the service view."; with no duration at all the headline is "No errors found; response time could not be judged." (never "no slowness").
- **Tests**: `test_discover.py`, `test_scope_rows.py`, `test_baseline.py`, additions in `test_m2g_runs.py`, `test_rules_m2g.py`, `test_live_questions.py` (new expectation keys `minRows`, `exactRows`, `minReads`, `summaryContains`, `rowsLack`, `headlineNotContains`); evals
  `id-alone-scopes-to-the-workflow`, `why-slow-names-the-slowest-span`.
- **Datadog (M6, `adapters/datadog.py`)**: `pup` with `--read-only`, five allowlisted commands (`logs search`, `traces search`, `monitors list`, `metrics query`, `dashboards get`); `supports` = `search_logs`, `get_trace`, `list_problems`, `get_dashboard`, `run_panel_query` (`service_health` is not supported yet, so it answers "links only"). `get_trace` is `traces search --query=trace_id:<32 hex>`; spans are reshaped to the Dynatrace keys (`service.name`, `start_time`, `span.name`, `request.is_failed`, `duration` ns), so the trace code is vendor-neutral. Config `agent.datadog.*` (`binary`, `site`, `app-key-ref`, `timeout-seconds`, `max-rows`). The API key is the connector's `secretRef` (`DD_API_KEY`), the application key comes from `app-key-ref` (`DD_APP_KEY`), read scopes only: `logs_read_data`, `logs_read_index_data`, `monitors_read`, `timeseries_query`, `dashboards_read` (`apm_read` later; `slos_read` optional). Log rows are flattened (`message`, `status`, `service`, `trace_id`, `correlationId`, `kubernetes.pod`...), only monitors in Alert or Warn are problems, dashboard panels carry their own thresholds (red conditional formats, `y > N` markers). `pup` 2.7.5 is bundled in the image with its checksum; `FLOWARK_DD_*` in `.env` (see `docker-compose.agent.env.example`).
- Live runner: `FLOWARK_TRACES=0` judges `needs: traces` questions (B2, B3) by `expectWithoutTraces` for a vendor whose traces are not read; `minClarifications` expects at least that many questions. Datadog result and open items: `docs/design/ai-assist-test-questions.md` "Datadog run".
- **Trace flow (any vendor with `get_trace`)**: `graph.flow_node` (after `externals`, before `answer`) reads one trace when the run has an identifier and the log lines carried a trace id (`subagents.read_flow`, shared with the trace agent through `ctx.spans`) and `Answer.flow` (additive, one line, max 400) says how the request moved and where a span failed: "Trace: Order Gateway → Product API → Fulfillment Worker. No span failed. The error is in the logs of Fulfillment Worker." (`rules.flow_line`; services are shown as the product's system names, else made readable). No trace tool, no trace id or no spans: no line. Tests `test_flow.py`.
- **Trace links use the resolved correlation id**: `InvestigationRequest.correlationId` (additive; the web sends `scope.correlationId`) makes trace links search the correlation id while log links keep the typed id (`InvestigationService.Context.identifierFor`). `LinkingIT`.
- **Splunk (M7, `adapters/splunk.py`, EXPERIMENTAL)**: `splunkctl` 0.1.2 (bundled; its release has no checksum file, the pinned `SPLUNKCTL_SHA256` is the downloaded file's). Three allowlisted commands (`search export`, `dashboard show`, `fired-alert list`); `supports` = `search_logs`, `list_problems`, `get_dashboard`, `run_panel_query`. Config `agent.splunk.*` (`binary`, `url` = management address `https://host:8089`, `insecure` for a self-signed certificate, `timeout-seconds`, `max-rows`); the Splunk token is the connector's `secretRef` (`SPLUNKCTL_TOKEN`). Time goes in as `--param earliest_time=... --param latest_time=...`. `splunkctl --read-only` also blocks searches (POST), so searches run with `--yes` behind `check_spl`, an allowlist of reading search commands (no outputlookup, collect, delete, sendemail, script, macros, rest...); every other command runs `--read-only`. Rows: the event's fields plus the fields inside a JSON `_raw` (`message`, `level`, `correlationId`, `trace_id`), noise (`_bkt`, `_cd`...) dropped. Dashboards: classic XML and Dashboard Studio panels with their searches (a document that declares entities is never parsed). **Experimental label**: `VendorAdapter.experimental` is shown as an assumption in every answer that read through it (`AdapterHub.experimental`) and as a badge and note in Settings -> Connectors, until `splunkctl` is GA. Tests `test_splunk.py`.
- **A vague question is asked the same way every time** (`graph._vague_clarification`, whatever the model wrote): when nothing is named (no workflow, system or id; intent `vague`) the first question is "What should I check? Pick one, or type a workflow, a system or an id (an order, refund or correlation id)." with the buttons `kind-workflow` "A workflow", `kind-system` "A system" and `kind-id` "An id (order, refund, correlation id)"; then "Which workflow should I look at?" / "Which system should I look at?" (the list) or "What is the id? Type it below ..." (two ways back); a typed id, workflow or system name is understood at any step. The model's own clarifying questions are kept when something is named and only details are missing (time window, kind of problem). Tests `test_clarify_loop.py`.
- **Agent trail** (`trace.py`, decision "Agent trail in the UI"): `RunContext.trace` (`TraceRecorder`) records spans through a context variable,
  so a span opened inside another becomes its child (also across the tasks LangGraph starts): `request` (`RunContext.__post_init__`),
  `orchestrator` model calls (`context.structured`: model, tokens, cost, prompt and reply), `clarify` (`run_orchestrator`: the question,
  the answer, the wait), `flowark_api` (`FlowarkTools._call`), `subagent` (`subagents.run_step`: `judge` code or model, the finding), `tool`
  (`AdapterHub.call`: the query, rows, a sample) and `attempt` (`AdapterHub._with_retries`: status, error, "retried after", the circuit opening;
  `SubprocessCliRunner` writes the masked command and the exit code into the current attempt). `RunContext.finish_trace` sends the `trace` event
  once at the end of every run (runs.py `finally`, also after a failure or a cancel; harness too); text only at logging level `full`, masked
  and capped (4,000 characters, 600 spans). Tests `test_trace.py`. An id in the question (`_ID_IN_TEXT`, ids with several dash parts) is used
  even when the model's focus named nothing, and Splunk's `null` (no results) is an empty answer.

### Saved prompts, health check and Dynatrace through MCP

Spec: `docs/design/saved-prompts-and-dynatrace-mcp.md`, contracts `docs/design/saved-prompts-contracts.md`.

- **`health_check`** (`intent.check_kinds`): no id and two or more of errors, response time, problems named; decided before `performance`. One step per system runs every check
  (`healthcheck.py`, always judged in code): error lines, p95 against the day before, open problems, attached dashboards. `Finding.checks[]`; the row is the worst check, and an
  unread check is `unknown`/`not_checked`, never `ok`. Not capped by `MAX_SCOPED_SYSTEMS`. A whole-product question asks `get_queries` once per application system. The
  verdict is `success` only when every system was fully checked.
- **Hints win** over the model's choice: a hinted workflow or system replaces the model's scope as a whole.
- **Saved query** (`RunRequest.savedQuery`, `saved_query.py`): no scope or plan; the query runs as it is through `run_panel_query`, at most 50 masked rows go to the model; status and
  verdict `info`; on a tool error or `problem` nothing is made up. `Finding.systemId` is 0 when the query is about no single system.
- **`POST /v1/queries/convert` and `/test`** (`queries.py`, `queries.schema.json`): blanks are found in code (same rules as the web mock's `convert.ts`); the model sees the query, never
  rows; words without exactly the query's blanks are retried once, then made in code. Both need `run_panel_query` on the connection.
- **Dynatrace MCP** (`adapters/dynatrace_mcp.py`): the registry is keyed by tool and transport. Only `execute-dql`; the window is written into the query as `timeframe:`; no dashboards.
  Argument name, result shape and the `timeframe:` form are UNVERIFIED on a tenant; only the `initialize`-based MCP revisions are spoken.
- Tests `test_health_check.py`, `test_queries.py`, `test_dynatrace_mcp.py`.

### AI services beyond Anthropic

Decision: `docs/decisions.md` ("AI services beyond Anthropic"). Only the model provider is open; the AI vendors stay Dynatrace, Datadog and Splunk. Tests `test_llm_providers.py` (fakes only).

- **Keys** (all `agent.llm.*`, env `FLOWARK_AGENT__LLM__...`): `provider` `anthropic` (default) | `openai` | `google` | `gateway`; `route` `direct` (default) | `gateway`; `key-ref` (default none); `openai.organization`, `openai.project` (none);
  `google.vertex` (false), `google.project`, `google.region`, `google.credentials-file` (none); `gateway.url`, `gateway.api-style` (`openai` | `anthropic`; `bedrock` fails "not supported yet"), `gateway.auth-header`, `gateway.auth-prefix`, `gateway.headers` (none).
- **Selection** (`llm/factory.select_client`): `provider: gateway` needs `api-style`; `route: gateway` plus a `gateway.url` sends the provider's client through the gateway (`api-style` wins when set); a route without a url goes direct. `build_model` returns `NoModel(reason)` when something is missing, so the run falls back with the reason in the trail.
- **Header secrets**: `gateway.headers` values starting `env:` or `file:` are resolved by `secrets.resolve_secret` on every call, never cached or logged; provider errors are passed through `redact`. An unreadable reference raises `ModelError("gateway header X: secret reference env:NAME is not set")`.
- **Models and prices are required** (`factory.config_problems`) for OpenAI, Google and an OpenAI-style gateway: `models.orchestrator|log|trace|health` and `pricing.<model>` must be set explicitly (`model_fields_set`, so `load_settings` merges raw values, not full dumps). Anthropic and an Anthropic-style gateway keep the defaults. A kebab-case `application.yml` leaves the keys under `pricing` and `headers` alone.
- **Extras**: `anthropic`, `openai`, `google` in `pyproject.toml`; the Docker image installs `--extra anthropic` only.
