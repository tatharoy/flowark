# Phase two: agent-driven Investigate (AI Assist)

**Status (2026-12-04): built in 1.0.0** as AI Assist (`apps/flowark-agent` and the API's `/ask`), with Dynatrace,
Datadog and Splunk (experimental) adapters. Not built yet:
- the Flow Pulse scheduler and page (the agent's pulse graph exists);
- the MCP transport (the adapters are CLI only);
- secret stores beyond `env:` and `file:` references.

How to use and set it up: the documentation site chapters `ai-assist.html` and `set-up-ai-assist.html`. Screens are in
`docs/design/post-mvp-ui.md`, decisions in `docs/post-mvp-decisions.md` and `docs/decisions.md`. Where the code differs
from this design, `docs/decisions.md` wins.

## Context

Flowark's direct links have been tested against Dynatrace, Datadog, Splunk and Grafana (ShopLark, on minikube and Docker). Phase two
lets a user ask in plain words, for example "what happened to PAY-123?" or "are my platforms OK?". Flowark then reads the tools
itself, read-only, and answers per system OK, failed or unknown, with evidence. The links stay in every row so the user can check by
hand.

Decisions taken with the user:

- **Runtime:** a **Python agent service built on LangGraph**, next to the Java API.
- **Planning:** an **orchestrator agent** plans. Questions can be vague ("are my platforms OK?"), so a lead model decides the steps
  and the fan-out, or asks one clarifying question.
- **Tool access:** per tool, the Flowark Admin chooses an **MCP server or the official CLI** (`dtctl`, `pup`, `splunkctl`, `gcx`, the
  Elastic CLI, the AWS or Azure CLI).
- **AI logging:** every step is written as a structured log line (prompt, tool call, tool output and model reply, PII-masked, with
  tokens and timings), at a level set in Settings (off, metadata or full). It goes to the logs only: nothing is stored in Flowark and
  there is no screen for it.
- **Tokens in and out** (and cost) are shown in the UI for every answer.
- **Fallback:** if the AI or a tool read fails, show the MVP links and say "AI query failed, check directly".

The post-MVP decisions still bind this design:

- read-only credential per tool, as a secret-store reference only
- PII masking before anything reaches a model
- log text passed as quoted data, never as instructions
- restricted systems show links only
- limits per investigation (time, reads) and per month (spend)
- answer shape: status, confidence (Confirmed, Inferred, Unknown), sources and evidence per system

## 1. Services and request flow

```
Web UI ──POST /api/v1/products/{p}/ask (SSE)──▶ Flowark API (Java, front door)
                                                   │ auth, role, restricted systems, AI enabled for env,
                                                   │ limits, connector config → signed run context
                                                   ▼
                                        Agent service (Python, FastAPI + LangGraph)
                                           orchestrator ─┬─ log agent    (per system)
                                                         ├─ trace agent  (per workflow / per system)
                                                         └─ health agent (problems, monitors, dashboards)
                                           tools: Flowark tools (calls back to the API) · vendor adapters (MCP | CLI)
                                                   │ events (plan, progress, per-system result, clarify, answer, usage)
                                                   ▼
                                        Flowark API relays them to the UI and logs each step; the agent service logs too
```

- **The Java API stays the front door and the source of truth.** It owns sign-in, roles, settings, connector config and the database.
  The agent service has **no database of its own and no user-facing port**.
- **Calls back carry the user's permissions.** The agent service reads Flowark data only through Flowark API calls, using a
  short-lived run token from the Java side that carries the user's permissions. Restricted systems and roles are enforced in one
  place.
- **Streaming.** The agent service streams events to the Java API (SSE), and Java relays them to the UI. The UI fills each row as soon
  as that system is checked, as the mock shows, and Cancel stops the run.
- **Repo:** a new module `apps/flowark-agent` (Python 3.12, `uv`, FastAPI, LangGraph, `pytest`, `ruff`, `mypy`), with its own
  Dockerfile and a service in the compose files, in its own pod on Kubernetes. It shares no code with Java; the contract is the API
  (OpenAPI for the callbacks, a JSON schema for events).

## 2. What we reuse from today's backend (as tools for the agents)

| Flowark tool (served by the Java API) | Built on | Gives the agent |
|---|---|---|
| `list_scope` | catalogs | products, environments, platforms, systems, workflows the user may see, with names and tags, for resolving vague questions |
| `get_workflow` | `WorkflowService` | entry point, systems, connections: protocol, sync/async, `logHints.response` success and failure indicators, correlation mapping |
| `get_queries` | `InvestigationService.investigate` (mode A/B/C) | per system and tool: the **exact query text** (`SystemLink.query`, `WorkflowLink.query`) and the deep link, for the window, identifier, region and errors-only flag |
| `get_system_context` | `ContextResolver` / `AttributesService.systemView` | fields and roles per tool, covering tools, deployed, region, dashboards |
| `get_connectors` | new connector config | per tool: MCP or CLI, capabilities, limits; never the secret, only its reference |

**Key reuse: agents never write vendor queries.** Flowark's dialects already produce SPL, DQL, LogQL, KQL, Datadog syntax and so on,
and their golden examples test them. The log and trace agents pass that query text to the CLI or MCP. A model-written query is
allowed only where a vendor tool itself offers natural language to query (for example `dtctl exec copilot nl2dql`), and is labelled
as such.

**What success and failure mean for a system** comes from data Flowark already holds:

- the connection's `logHints.response`: success and failure indicators, status codes, retryable codes
- the identifier and its field (`correlationMapping`)
- the error level

The question of where each step's success message is stored is answered by `logHints`, with one addition: an optional per-step
success message on the connection.

## 3. Agents (LangGraph)

**Orchestrator (lead model, default Sonnet):**

- Understands the question.
- Calls `list_scope` and `get_workflow`.
- Decides the plan: which systems, which signals (logs, trace, health), what runs in parallel and what waits. For example: read the
  entry system first, then fan out to its downstream systems.
- When it cannot turn the question into queries, it **asks the user**, one question at a time, as a LangGraph `interrupt` that the UI shows with
  buttons (and "Something else" with a text box). It may ask **as many as it needs, up to 4 per run**, each narrowing the question toward a
  query that is easy to run: which system or workflow, which environment, which identifier or id type, which time window, errors or
  slowness. It never asks what it already knows (the product, the environment selected on screen, ids and time phrases in the question),
  never repeats a question, and after the cap it states its assumptions and proceeds, or says plainly what it could not understand.
- Writes the final answer from the subagents' structured findings: headline, cause, impact, per-system rows, suggested follow-ups.

**Subagents (smaller model, default Haiku), each with a narrow job and its own small context:**

- **Log agent:** one per system. Takes the Flowark query, runs it through the vendor adapter, reduces the result to counts and the
  first relevant lines (in code), and judges ok, failed or unknown against the success and failure indicators.
- **Trace agent:** finds the trace for the identifier or entry point and reports the spans per system: errors, slow spans, where the
  request stopped.
- **Health agent:** problems, monitors and alerts open for the system's services in the window, plus the dashboards and SLOs the tool
  can read. Flowark never sets thresholds; it takes red and amber from the tool.

**Fan-out:** LangGraph `Send` runs subagents in parallel (map-reduce), and the orchestrator can do it in several waves. Every
subagent returns a **typed finding**, not prose:

```
status: ok | failed | affected | unknown
confidence: confirmed | inferred | unknown
summary, evidence[] (masked lines), sources[] (tool + kind + query id), linkIds[], error?, tokens
```

This matches the `Finding` shape the post-MVP mock already uses.

## 4. Vendor adapters (MCP or CLI, chosen per tool by the Flowark Admin)

- One adapter class per vendor, behind one interface: `search_logs(query, window)`, `get_trace(id)`,
  `list_problems(services, window)`, `service_health(service, window)`, `read_dashboard(ref)`. Each vendor declares which of these it
  supports.
- **Each adapter has two transports:**
  - **MCP** (`langchain-mcp-adapters`): the official server.
  - **CLI**: the official binary, pinned to a version and bundled in the agent image. It is run as a subprocess with no shell, a
    fixed argument list, `--json`/`--agent` output and a time limit.
- **Read-only allowlist per adapter:** only named read commands and MCP tools are callable. Everything else (`apply`, `delete`,
  `create`, write MCP tools) is refused in code before it runs, and the refusal is logged.
- **Credentials:** read from the secret store at call time by reference (Vault, AWS Secrets Manager, Azure Key Vault and so on),
  passed to the subprocess or MCP session as environment or headers, and never written to disk or logs. A credential that can write
  is refused when the connector is saved and on every test.
- **Per-tool limits:** concurrency cap (the "searches at a time" in the mock), rate limit, and a circuit breaker: after repeated
  failures the tool is skipped for this run and its rows show links only.

## 4a. Reading dashboards

The agents also read the custom dashboards Flowark knows and say what they mean for the question. Example: a Kafka dashboard shows
consumer lag per topic, so the answer says "lag on `orders.created` was high 14:00–14:20, so order processing was slow".

**Which dashboards.** The ones already stored on the system, platform and workflow (`dashboards`, `DashboardHit`, with tool and URL).
Each needs a machine-readable reference: parsed from the URL per vendor (Datadog dashboard id, Grafana uid, Dynatrace dashboard id,
Splunk dashboard name), or an optional `ref` stored next to the URL when the URL does not carry it.

**How they are read.** The health agent asks the vendor adapter for the dashboard definition (CLI or MCP): Datadog dashboard JSON
widgets, Grafana panel targets, Dynatrace tiles with DQL, Splunk Dashboard Studio searches. It keeps only the panels relevant to the
system (dashboard variables or filters matching the system's attributes, such as topic, service, consumer group), then runs each
panel's own query for the investigation's time window through the same adapter. It reads the data, not pixels, so charts drawn on a
canvas are no problem.

- New adapter operations: `get_dashboard(ref)` and `run_panel_query(panel, window, variables)`.
- Panels per dashboard are capped, and every panel query counts against the reads per investigation.

**Deciding "high".** Flowark still never sets thresholds. In order of preference:

1. Thresholds or markers defined on the panel itself (Grafana thresholds, Datadog conditional formats or markers): **Confirmed**.
2. A monitor, alert rule or problem on the same metric (Datadog monitor, Grafana alert, Dynatrace problem): **Confirmed**.
3. A comparison with the same window yesterday or last week, computed in code: **Inferred**, with the baseline shown.
4. None of these: report the value and the trend without calling it high or low.

**Into the answer.** The health finding per system carries panel name, value, trend and verdict. The orchestrator links it to the
question: lag high on a topic the workflow consumes makes the consumer system **Affected**, with the likely cause **Inferred** and the
source "Kafka lag dashboard (Grafana)". The dashboard link stays in the row whatever happens; a dashboard that cannot be read is shown
grey with that said, and keeps its link.

## 4b. External systems

For a system with `metadata.boundary: external` (another product team's system, or a third party), the agents only say **whether
that system failed and with what error, as seen from our side**. They never go deeper to find its root cause and never read that
system's own logs, traces or dashboards, even if a connector could. The answer points the user to the owning team.

**Where the evidence comes from.** Only the calling internal system's side of the connection:

- the caller's logs for the identifier: HTTP status, timeout, error message, for example "Customer API answered 503 after 30 s"
- the caller's client span to the external system in the trace (status, duration)

The `Plan` never contains log, trace or health steps on an external system, and the orchestrator is told not to add them.

**The external row in the answer:**

- status `failed`, `ok` or `not_reached`, with confidence **Confirmed** when it comes from the caller's logs or trace
- reason: the error as the caller saw it
- no likely-cause analysis inside that system
- a **Contact** block from `metadata.externalInfo`: owner team, point of contact, escalation channel, docs link and SLA, plus the
  system's status page when it has one
- no tool links into it (the existing rule `EXTERNAL_SYSTEM`)

**The orchestrator's summary** says where our side ends, for example "Order API's call to Customer API (Customer 360) failed with
503; contact the Customer 360 team (#cust-360-oncall)". The incident summary lists it under "Handed over to".

**Contracts.** `Finding` gets an optional `contact` object (`ownerTeam`, `pointOfContact`, `escalationChannel`, `docsUrl`, `sla`,
`statusPageUrl`) and `observedFrom: <caller system>`, saying the finding was observed from the caller (section 10).

## 4c. What a question names, and which signal fits which system

Decided 2026-12-02 after the first live runs on ShopFlark and Dynatrace. Two things were wrong: a question like "what happened to order
ORD-F58611" was searched as a correlation id, so every system answered "no log lines"; and databases and Kafka, which do not push
logs, were reported as Unknown, so a healthy order read like an incident.

**Searching an identifier (revised 2026-12-02, after the user's review).** People type any id: an order, payment, customer or client
number, or a correlation id. Flowark does not guess one kind and hope:

1. **Search it as typed, wherever it can be.** The first query per system looks for the id in the correlation field (exact) **or** as
   free text in the log message (a `contains`/like search, because object ids are usually only in the text and are not indexed fields).
   The id's kind (object id or correlation id) is still decided in the `focus` step from the words and the shape of the id (as in the
   classifier), and it decides which field is used first; the free-text alternative is always part of the same query, so one read
   covers both. `get_queries` takes `identifierRole` (`correlation_id`, `object_id` or `any`); `any` builds the combined filter.
2. **Follow the chain.** The lines found in the first systems usually carry the correlation id (a structured field such as
   `correlationId`, `trace_id`, or text such as `corr=...`). The agent takes it from those lines and searches the systems that returned
   nothing with it, exactly (the exact match is indexed and fast). The answer says which ids were used ("AI Assist searched order id
   ORD-F58611 and followed correlation id ui-zfsjp8yt").
3. **The other way round.** If an id given as a correlation id finds no lines anywhere, search it as free text; if it finds nothing
   either, say so plainly. The agent never reports "nothing found" after trying only one form.
4. The kind goes into the answer's `scope` (`identifierRole`, plus the followed `correlationId`), so Manual search shows the same links.
5. A system with no field of the role gets the free-text search (as built in the linking engine). All of it is read-only, spends no
   tokens (it is code and Flowark's own queries) and counts against the reads of the run.

**Which signal fits which system.** The type of a system says where its evidence is:

| System type | Read | When there is no source |
|---|---|---|
| application, gateway, worker, function | logs, trace and health (as in section 3) | `unknown` "No log lines found." |
| database, messaging (Kafka, queues), storage (buckets), cache, cluster, load balancer | **health only**: the dashboards attached to it, its monitors and open problems, and its own metrics (consumer lag, CPU, memory, connections, disk). No log search. | `not_applicable` |
| external | the caller's side only (section 4b) | `not_reached` or the caller's error |

- `not_applicable` is a new status (additive in `flowark/v1`). It means "this kind of system is judged from its dashboards and none is
  attached": grey, "Not read", with the one line "No logs for this system. Attach a system dashboard to see its health." It is **not a
  problem** and never counts as Unknown in the headline, the assumptions or the counts.
- `unknown` is only for a system that should have evidence and has none (an application with no log lines for the identifier).
- A database or broker with a dashboard that shows a problem (lag over the panel's threshold, CPU high, connections exhausted, an open
  problem) is `affected` or `failed` with that evidence, as in section 4a. A dashboard with no problem is `ok`.

**How the answer reads.** The overall verdict is computed in code from the findings and the model only words it:

- **Failed**: any system failed. The headline names it and the cause in one line.
- **Success**: at least one application is `ok` and none failed or is affected. The headline says so plainly, with the evidence: for
  example "Success: Order Gateway accepted the order and got a 201 from Product API; no system with logs shows an error." Systems that
  were not read are not mentioned as a problem (at most one neutral sentence: "Database and Kafka health was not read: no dashboard is attached.").
- **Unclear**: no application has evidence either way. Only then is "could not be confirmed" the headline.
- The note "several systems returned no log lines" counts application systems only.
- Likely cause and impact are written only when something failed or is affected; for a success they are left out.

Contracts (all additive): `Status` gains `not_applicable`; `get_queries` request gains `identifierRole` (`correlation_id`, `object_id`
or `any`) and an optional second identifier (`correlationId`, the followed one); `AnswerScope` gains `identifierRole` and
`correlationId`; `Answer` gains `verdict` (`success`, `failed`, `unclear`).

## 5. Budgets, retries and failure

| Limit | Where set | What happens when reached |
|---|---|---|
| Time per investigation | Settings → AI model (30 s / 60 s) | stop, unchecked systems become Unknown with links ("Keep checking" restarts the rest) |
| Reads per investigation | Settings → AI model (for example 40) | the same |
| Spend per month | Settings → AI model | Investigate falls back to links only, with a message |
| Max turns per agent | agent-service config (`agent.limits.*`), tested defaults: orchestrator 12, subagent 6 | the agent returns `unknown` with what it has |
| Max tokens per agent (in and out) | agent-service config (`agent.limits.*`), tested defaults: orchestrator 60,000, subagent 20,000 | the same |
| Retries per tool call | agent-service config (`agent.retries.*`), default 2, exponential backoff, only for retryable errors (timeouts, 429, 5xx) | the system is shown Unknown, with the tool error ("Splunk: 401, token expired") |

Settings also gets a **kill switch per environment** (the "where AI may be used" table already in the mock).

**Fallback:** any agent-service failure (down, model error, timeout before any result) returns the MVP investigation result with the
message *"Flowark could not check the systems automatically; use the links below."* Partial failures keep the finished rows and grey
the rest, never red.

> **Update 2026-12-04:** the agent trail is shown in the UI per run (decision "Agent trail in the UI" in `docs/decisions.md`): the
> contract is the `trace` stream event (`TraceData`, `TraceSpan` in `events.schema.json`), still not stored.

## 6. AI logging (logs only, nothing stored)

Decision record (**supersedes** the 2026-11-30 record that added a stored AI activity log with a Flowark Admin viewer): AI activity
is **not stored in Flowark and not shown in the UI**. It is written to the application logs.

- **One structured log line per step,** as JSON on stdout, each with the run id (`X-Flowark-Request`):
  - question, user, product, environment
  - the plan
  - each model call: model, tokens in and out, latency, and at the `full` level the prompt and the reply
  - each tool call: adapter, transport, command or MCP tool and arguments without secrets, exit status, duration, and at the `full`
    level the output after PII masking, capped in size
  - retries, errors and every validation failure
  - the final answer, at the `full` level
- **Written by both services:** the agent service logs its own steps and the Java API logs what it relays, so one run id finds the
  whole run in the log platform.
- **A level in the agent-service config** (`agent.logging.level`, not a Settings screen):
  - `off`: nothing about AI runs is logged.
  - `metadata`: what ran, statuses, tokens, timings and the run id. No text.
  - `full`: adds prompts, model replies and tool output, PII-masked.
- **Retention, search and access** belong to the organization's log platform. Flowark has no clean-up job, no viewer and no export.
- **Nothing about an investigation is stored in Flowark's database.** This restores the earlier rule "nothing stored about an
  investigation" (there is no exception: token usage per run goes to the logs only, see section 7).

## 7. Tokens and cost in the UI

- Every model call reports usage (`usage_metadata`). The agent service totals it per run and per agent.
- The answer card shows "AI: 18,240 tokens in · 1,180 out · $0.11", with the request id in the tooltip.
- **Each run's tokens and cost go to the logs only** (section 6), so the log platform can report usage. There is no usage table in Flowark and no per-run record.
- **The monthly spend cap** keeps a single running total per month and nothing per run.
- Nothing about an individual investigation is stored. This supersedes the earlier decision "token usage per request in Settings → AI model".
- **Cost** comes from the gateway's response when it gives one, otherwise from a price list per model in the agent-service config (`agent.pricing.*`, shipped with defaults).

## 8. Agent-development practices applied

1. **Least privilege:** read-only credentials, a read allowlist per adapter, Flowark data only through Flowark's API with the user's
   own permissions.
2. **Deterministic where possible:** Flowark builds queries and links, and code reduces tool output. Models plan, judge and summarise.
3. **Narrow subagents with isolated context:** each one sees only its system's data and returns a typed finding, checked against a
   schema (Pydantic). On an invalid output it retries once, then returns `unknown`.
4. **Untrusted data:** log text, trace attributes and tool output go in delimited data blocks, are never instructions, and are
   PII-masked before the model.
5. **Bounded everything:** turns, tokens, time, reads, retries, concurrency, monthly spend. LangGraph `recursion_limit` and per-node
   `RetryPolicy`.
6. **Model tiering and prompt caching:** a strong model for planning and the summary, a small model for the subagents. Stable system
   prompts and tool schemas are cached.
7. **Versioned prompts:** each agent's instructions live as skills (Skill Library), with versions, so a change is traceable in the
   logs.
8. **Observability:** OpenTelemetry GenAI spans per model and tool call, exported to the company's own tracing. The logs
   give the readable view.
9. **Evals before release:** a golden set of questions per demo product, with **recorded tool outputs replayed** (no live tools in
   CI). They check the plan, the findings, the fallback paths and the budgets, and run on every change to prompts or adapters.
10. **Human in the loop:** it asks when it does not understand, up to 4 questions per run, each with buttons. Flowark never acts on its own: no writes and no posting.

## 9. Changes to the Java API (later, when built)

- `POST /api/v1/products/{p}/ask` (SSE): validates the request, builds the run context, relays events and logs each step.
- Internal callback endpoints for the Flowark tools in section 2, authenticated with the run token.
- Connector config at the organization level, per tool: transport (MCP or CLI), MCP server address, CLI version, secret reference,
  limits, retries.
- New settings (Settings → AI model, Flowark Admin): AI on or off per environment, limits per investigation (time, reads) and the
  monthly spend cap. Today's `ProductSettings` AI fields move to the organization level. Everything else about the agents is
  agent-service config (section 12), not API settings.
- `logHints`: an optional success message per step.

## 10. Contracts (JSON schemas)

Every message between the parts is **valid JSON against a defined, versioned schema**. Nothing is passed as free text: not between
the API and the agent service, not between agent and tools, not between subagent and orchestrator, not in the events the UI gets.

### The contracts

| Contract | Direction | Main fields |
|---|---|---|
| `RunRequest` | API → agent service | run id, product, environment, question, time window, user-permissions token, limits (time, reads, turns, tokens), connectors without secrets (transport, capabilities, limits), model per role |
| `list_scope`, `get_workflow`, `get_queries`, `get_system_context`, `get_connectors` (request and response each) | agent → API | the Flowark tools of section 2; each has its own request schema and response schema, always with the run id; errors use the API's error envelope |
| `AdapterRequest` | agent → vendor adapter | operation (`search_logs`, `get_trace`, `list_problems`, `service_health`, `get_dashboard`, `run_panel_query`), tool, query text, window, variables |
| `AdapterResult` | vendor adapter → agent | normalised whatever the transport: rows or counts, truncated flag, tool, transport (`cli` or `mcp`), duration, error code and message |
| `Plan` | orchestrator | steps, each with system, signal (logs, trace, health), depends-on, parallel group |
| `SubagentTask` | orchestrator → subagent | run id, step id, system, signal, queries or dashboard refs, window, budgets |
| `Finding` | subagent → orchestrator | status, confidence, reason, evidence (masked lines), sources, link ids, `checkError`, tokens (section 3); optional `contact` and `observedFrom` for external systems (section 4b) |
| `Clarification` and `ClarificationAnswer` | orchestrator → UI, and back | the one question, the buttons (id and label), the chosen id |
| Stream events | agent service → API → UI | `plan`, `progress`, `system_result`, `clarify`, `answer`, `usage`, `fallback`, `error`, each with run id, sequence number and version |
| `PulseRequest` | Java API scheduler → agent service | run id, product, environment, window, business hours, the workflows and systems to check with their success-message and failure queries and dashboard refs, connectors without secrets, limits, model for the summary (optional) |
| `PulseResult` | agent service → Java API | per workflow step: messages counted, failures counted, status; per dashboard: panels, values, verdict and its source; tools skipped; headline summary (optional); window; usage |
| `Answer` | orchestrator → UI | headline, cause, impact, per-system rows (a `Finding` each), follow-ups, assumptions |
| `LogEntry` | agent service and API → stdout | run id, step, kind (model call, tool call, validation failure, retry), content at the chosen level, tokens, timings |
| `Usage` | agent service → API → UI | tokens in and out per agent and in total, model, cost and its source (gateway or price list) |

### One source

- JSON Schema files (draft 2020-12) live in the repo next to the product definition schema, for example
  `docs/schema/agents/*.schema.json`, each with an id and version such as `flowark/v1`.
- The Python side generates its Pydantic models from them. The Java side gets records in `flowark-model` and validates with the
  same schema files. There is no hand-written copy of a contract on either side.
- Each schema has **golden JSON fixtures**, with a contract test on both sides, as the model module already requires.

### Validation at every boundary

- Model output is requested as structured output (a tool call or a JSON-schema response format) and validated. An invalid output is
  retried once with the validation errors, then becomes `unknown` with a note.
- An invalid tool or adapter result is a `checkError` on that system and is never passed to a model.
- An invalid event never reaches the UI.
- Every validation failure is written to the logs.

### Compatibility

Changes inside a version are additive only. A breaking change is a new version (`flowark/v2`), and both sides can read the old
version during a rollout.

## 11. Flow Pulse (scheduled checks)

Flow Pulse is the scheduled health check of a product (screens in `docs/design/post-mvp-ui.md`). It reuses the adapters, the read-only
allowlist, the dashboard reading (section 4a) and the logging of Investigate, but **plans nothing**.

- **Scheduler in the Java API.** It owns the settings: one interval per environment, and business hours. When a product and an
  environment are due, it sends one `POST` (`PulseRequest`) to the agent service, because the CLI and MCP adapters live there.
- **A fixed pulse graph, not the orchestrator.** The agent service runs the same steps every time: messages flowing, dashboards, then
  the result. No planning, no clarifying question.
- **Messages flowing, per workflow step.**
  - The dialects build a **count query** for the step's success message (the per-step success message in `logHints`) and for its
    failure indicators over the window, and the adapter runs it.
  - **Red:** zero success messages during business hours, or during a scheduled workflow's run window.
  - Failure counts are shown as numbers ("212 of 1,198 failed"). Flowark sets no thresholds of its own.
- **Dashboards.** The same reading as Investigate: run each panel's own query, then judge it in this order: the panel's threshold, then
  a monitor or alert on the same metric, then the tool's open problems.
  - There is **no baseline comparison** in scheduled runs, so nothing is red because of an inference.
  - Tools with no panel data (Kibana, the Internal Log Portal) show **links only**. This closes open item 5 in `docs/design/post-mvp-ui.md`.
- **AI is used for two things only:**
  - one small-model call for the headline summary;
  - "Investigate this", which opens Investigate pre-filled with the workflow, the systems and the window; the agents take over there.

  Without a model the page shows statuses with no summary, the agreed behaviour.
- **Coverage tab:** worked out from the configuration with **no tool reads**, plus "broken or empty dashboard" from the last run.
- **Stored:** only the **latest result per product and environment**, overwritten on each run, with no history. The page needs it for
  "Checked 14:00-14:30" and the e-mails need it to detect a change.
- **Limits:**
  - scheduled reads respect each connector's rate cap;
  - a run that would overrun its interval is skipped, not stacked;
  - an open circuit breaker greys that tool's rows.
- **E-mail** goes to the owning team only when a workflow turns red or recovers.
- **Logging:** each run is written to the logs at the AI logging level (section 6), under its own run id.

## 12. Configuration of the agent service

Decision record (**supersedes** the Settings-based one: a model per role, gateway, retries, price list and AI logging in Settings →
AI model): these are **agent-service configuration**, not UI. They live in `application.yml` or environment variables, set per
installation through Helm values or `.env`.

- **Every key ships with a default, and the defaults are the values Flowark's evaluation set tested.** An installation overrides a
  value only if it needs to, for example when its organization allows only certain models.
- Secrets stay secret references (never values) in the config.
- What stays in Settings → AI model (an admin decision per installation, changeable without a restart): AI on or off per
  environment, limits per investigation (time, reads) and the monthly spend cap.

| Key | Default | Meaning |
|---|---|---|
| `agent.models.orchestrator` | `claude-sonnet-5-5` | model that plans and writes the answer |
| `agent.models.log`, `.trace`, `.health` | `claude-haiku-5-5` | model of each subagent role |
| `agent.limits.orchestrator.max-turns` / `.max-tokens` | 12 / 60,000 | stop after this many turns, or tokens in and out |
| `agent.limits.subagent.max-turns` / `.max-tokens` | 6 / 20,000 | the same, per log, trace and health agent |
| `agent.retries.max` | 2 | retries per tool call, only for timeouts, 429 and 5xx |
| `agent.retries.backoff` | exponential, from 1 s | wait between retries |
| `agent.concurrency.per-tool` | the connector's own cap | searches at a time against one tool |
| `agent.logging.level` | `full` | `off`, `metadata` or `full` (section 6) |
| `agent.llm.route` | `direct` | `direct` to the provider, or `gateway` through the company's AI gateway |
| `agent.llm.provider` | `anthropic` | provider when direct (Anthropic, Bedrock, Vertex AI, Azure OpenAI, OpenAI) |
| `agent.llm.gateway.url`, `.api-style`, `.headers` | none | gateway address, API style (OpenAI-compatible, Anthropic Messages, Bedrock) and extra headers |
| `agent.llm.key-ref` | none | **secret reference** to the provider or gateway key, never the key |
| `agent.pricing.<model>.input` / `.output` | shipped price list | price per million tokens, used when the gateway reports no cost |

## Access each read needs (Dynatrace token, Datadog keys)

Every credential is read-only and only a **reference** to it is stored (`env:` or `file:`). Give the agent exactly these and no
more; a missing one shows up as that system being Unknown with "not allowed" (never red), and the links stay.

**Dynatrace (`dtctl`)**: one platform token (`dt0s16.`) in `DT_API_TOKEN`, plus the platform address (`.apps.dynatrace.com`, not `.live.`).

| Flowark read | dtctl command | Scope the token needs |
|---|---|---|
| `search_logs` | `query` (`fetch logs`) | `storage:logs:read` |
| `get_trace`, `service_health` | `query` (`fetch spans`) | `storage:spans:read` |
| `list_problems` | `query` (`dt.davis.problems`) | `storage:events:read` |
| `service_health` and `get_trace` entity names | `query` | `storage:entities:read` |
| `run_panel_query` on a metric tile | `query` (`timeseries`) | `storage:metrics:read` |
| `get_dashboard` | `get dashboard` | `document:documents:read` |

Grail reads may also ask for `storage:buckets:read`; add it only if a read answers "bucket permission denied". Never add a
scope that ends in `:write` or `:delete`; `dtctl` runs with safety level `readonly` as well.

**Datadog (`pup`)**: two keys, passed as `DD_API_KEY` (the connector's secret reference) and `DD_APP_KEY` (`agent.datadog.app-key-ref`,
default `env:FLOWARK_DD_APP_KEY`), plus the site (`agent.datadog.site`). The **API key has no scopes**; every permission is on the
**application key**, best created under a dedicated service account (Organization Settings, Service Accounts) with only these scopes:

| Flowark read | pup command | Scope on the application key |
|---|---|---|
| `search_logs` | `logs search --storage=indexes` | `logs_read_data`, `logs_read_index_data` |
| `list_problems` | `monitors list` | `monitors_read` |
| `run_panel_query` | `metrics query` | `timeseries_query` |
| `get_dashboard` | `dashboards get` | `dashboards_read` |
| later: `get_trace`, `service_health` (APM) | `traces search`, `traces get` | `apm_read` |
| optional, not used yet: SLO health | `slos list` | `slos_read` |

`pup` is always started with `--read-only`. A key without a scope answers 403 Forbidden for that command only (checked: the
trial key without `slos_read` gets 403 on `slos list` and works for the rows above). Flex log storage is not needed: the adapter
always passes `--storage=indexes`, which avoids the "Flex unavailable, retried" warning.

**Splunk (`splunkctl`, experimental)**: one Splunk authentication token (Settings, Tokens; the JWT) in `SPLUNKCTL_TOKEN`, the management
address in `agent.splunk.url` (`https://<host>:8089`, not the Splunk Web address), and `agent.splunk.insecure: true` only for a self-signed
certificate (`splunkctl` has no CA option). Token authentication must be enabled in Splunk, and the token should belong to a user whose
role can only search the indexes in question. **Experimental, not GA:** `splunkctl` is labelled experimental by Splunk and is not covered by
support contracts, so Flowark labels Splunk reads experimental too (Settings, Connectors, and an assumption in every answer that read Splunk)
until `splunkctl` is GA. Splunk also offers an MCP server (Splunkbase app 7931, described as beta); Flowark has no MCP transport yet, and
that server needs its own MCP tokens (regular Splunk tokens do not work), so it is the later route, not the first.

| Flowark read | splunkctl command | What the token's role needs |
|---|---|---|
| `search_logs`, `run_panel_query` | `search export` | the `search` capability and access to the index (a search is a POST, so `--read-only` cannot be used: the agent only lets reading search commands through) |
| `list_problems` | `fired-alert list` | read access to alerts |
| `get_dashboard` | `dashboard show` | read access to the dashboard's app |
| not read through Splunk | `get_trace`, `service_health` | traces live in Splunk Observability or Tempo |

## Answered since

1. **CLI sign-in on a server:** non-interactive, read-only credentials from the secret store, no browser login. Per vendor:
   - `dtctl`: a Dynatrace platform token with read scopes.
   - `pup`: `DD_API_KEY` plus a read-scoped `DD_APP_KEY`, or `DD_ACCESS_TOKEN`.
   - Splunk: a token for a read-only role.

   Where a vendor offers OAuth client credentials, mint a short-lived token per run instead of a long-lived one. Confirm the exact
   environment variable names per CLI version before building.
2. **Models:** set in the agent-service config per agent role (section 12), not in Settings. The defaults are Sonnet for the
   orchestrator and Haiku for the subagents, as tested by the evaluation set. The company gateway is optional: direct to the
   provider or through a gateway.
3. **Placement:** the agent service is a separate service, in its own pod on Kubernetes.
4. **Runtime: LangGraph (Python), final.** The Claude Agent SDK talks only to Claude (Anthropic, Bedrock, Vertex, Microsoft Foundry,
   or Anthropic-compatible gateways). Copilot and Azure-OpenAI-only enterprises would need a fragile translating gateway, and the SDK
   runs a heavy Claude Code process per agent.
   - LangGraph is model-agnostic and runs in one async process.
   - Claude stays the default and is the best tested.
   - Claude's practices are applied by hand: narrow subagents, typed outputs, prompt caching, budgets.
   - The design keeps a thin "agent runtime" seam, so a Claude-SDK runtime could be added later for Claude-only customers. It is not
     built now.

## Verification walk-throughs (on paper, before any code)

Against the ShopLark setup. Each walk-through must hold against the mock states and the budgets above.

1. **"What happened to `<order id>`" (workflow known).**
   The orchestrator calls `list_scope` and `get_workflow` and finds the order workflow. `get_queries` returns, per system and tool,
   the exact query and deep link for the identifier. It reads the entry system first, then fans out the log agents (one per
   downstream system), and the trace agent follows the identifier through the spans. Each agent returns a typed finding and the UI
   fills rows as they arrive. The orchestrator writes the headline, cause and impact; failed rows show the error line as masked
   evidence, and every row keeps its link. Budget check: reads equal systems plus one trace, well inside 40; tokens are shown on the
   answer.
2. **"Are my platforms OK?" (vague).**
   There is no identifier and no single workflow, so the orchestrator either plans mode C across the platforms the user may see
   (health agents per platform, log agents only where the health agent flags something) or asks one clarifying question with
   buttons (which environment, which platform). A platform with no readable tool shows Unknown with its links. Budget check: the
   plan is capped by the reads limit; when it is reached the rest are Unknown, with "Keep checking".
3. **Splunk down (fallback).**
   The log agent for Splunk gets 5xx or a timeout, retries twice with backoff, and the circuit breaker then skips Splunk for the
   rest of the run. The affected rows are Unknown (grey, never red) with "Splunk: unavailable" and the Splunk links; the other
   systems answer normally and the answer says what could not be checked. If the whole agent service is down, the page returns the
   MVP link result with "Flowark could not check the systems automatically; use the links below."

Still to confirm before the design is final: each vendor CLI's read-only, non-interactive credential, against its documentation
("Answered since" 1).

## Mocks updated for this design

Done in the post-MVP app mock (`apps/flowark-web/src/post/`) and the static design pages; the list below is what each one now shows.

- **Settings → Connectors:** connection type (MCP or CLI), CLI version, MCP server address, retries per connector.
- **Settings → AI model:** reduced to AI on or off per environment, the limits per investigation (time, reads), the monthly spend cap. Models, gateway, retries, prices, concurrency and the logging level are no longer in the UI (section 12).
- **Investigate answer:** the evidence for a dashboard finding (panel, value, baseline), and the external row with its Contact block.
- **Settings → Connectors:** whether each tool can read dashboards.
