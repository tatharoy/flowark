# Post-MVP decisions (designed in mocks, not built)

Decisions taken while designing the post-MVP UI (Nov 2026) on branch `claude/post-mvp-ui-mock-d74d43`. Nothing here is implemented
in the API: the screens exist as static design pages (`docs/wireframes/flowark-post-index.html`) and as the post-MVP app mock
(`docs/wireframes/flowark-app-mock-post-mvp-ui.html`, `npm run build:mock-post`) on canned demo data. The backend design comes
next and will differ from today's API. Screens and states are described in `docs/design/post-mvp-ui.md`.

Where this file conflicts with `docs/prd.md` (Post-MVP Planned Features) it takes precedence for post-MVP work, the same way
`docs/decisions.md` does for the MVP. Items marked **Open** are not decided.

## Product scope

| Decision | Resolution |
|---|---|
| Natural-language investigation | It lives **inside Investigate**, not on a page of its own. A question box sits above the existing fields (kept under "Or use the fields"), with example prompts ("Try one of these"). It is not only "what is wrong": what happened to an identifier, was it created in every system, is something wrong in a region or cloud (provider and status-page outages), is a workflow or system healthy. |
| Answer shape | One answer: OK or failed per system, the error, the likely cause, the evidence and its source, with a confidence label per claim (Confirmed, Inferred, Unknown). The user does not have to open links; the tool links stay in every row as proof. Flowark asks at most one clarifying question (with buttons), otherwise it states its assumptions in a chip row. |
| Agents | The agents behind the answer are an implementation detail and are **not shown** in the UI. |
| Incident summary | A drawer on the Investigate answer. The text can be edited and copied or downloaded. Flowark does **not** post it anywhere. |
| Sessions | Out. Flowark is not a tool for keeping past investigations (no save, share, resume or notes). Nothing is stored about an investigation; AI steps and token usage go to the logs only (see "Phase two: agents", which supersedes the 2026-11-30 activity-log record). |
| Dashboard | Out. Flow Pulse is the only Monitor page. |
| Flow Pulse purpose | The health of the **product** on a schedule, not of one identifier: (1) **messages flowing** per workflow, from success messages in the logs over the last period (none during business hours = red, e.g. a Kafka consumer that logs no received messages); (2) a one-line summary of the **dashboards the teams already built** per platform and system. Shared or parameterized dashboards (one SLO dashboard for all APIs, read per service) count. |
| Flow Pulse suggestions | The Coverage tab only **suggests**: a step without a success message, missing message-flow views, SLO/SLA dashboards, alerts, status links of external SaaS, broken or empty dashboards. No tracking of done or dismissed (a suggestion disappears once the thing exists), no exports, no dashboard JSON, no "create it in": Flowark does not tell SREs how to do their job. |
| Thresholds | Flowark defines **none**. Red and amber come from the tools' own panel thresholds and alert states; message flow is red when a step logged no success message in the period. |
| Check frequency | In Settings → Flow Pulse as a list of **one row per environment** (environment + interval), so adding an environment needs no UI change. Business hours (days, hours, time zone) there too; scheduled workflows get a run window on the workflow. |
| Who is told | E-mail to the owning team (the Teams contact e-mail) and a weekly coverage summary, in Flow Pulse settings. Slack and PagerDuty are separate connectors, **off by default**, because they send messages outside Flowark. |
| Status pages | Not a Settings item. A status link belongs on the external system (or the platform's regions for provider health); Flow Pulse reads it and Coverage flags a SaaS system with none. |

## Read-only rule, post-MVP

| Decision | Resolution |
|---|---|
| Rule | The MVP rule "never call the tools" becomes: Flowark makes **read and query calls only**, with a read-only credential chosen **per tool**. A tool without read access keeps the MVP behaviour (links only). |
| What Flowark never does | Write, restart, acknowledge or close anything in a tool; create dashboards or alerts in a tool; send test traffic or synthetic transactions; set thresholds. Acknowledging in Flowark changes only Flowark. |
| Credential check | A credential that can write, delete or change anything is refused when saved and on every test. |
| Decision record | **Closed.** Flowark makes **read and query calls only, with a read-only credential per tool**, replacing "never call the tools" for post-MVP work. Reads go through a per-vendor adapter with a read allowlist (see `docs/design/ai-agents.md`). |
| Records to update | `CLAUDE.md` and `docs/decisions.md` still say "never call the tools" for the MVP; update them when the first post-MVP code lands. |

## AI use

| Decision | Resolution |
|---|---|
| Opt-in | AI is opt-in per environment and per use (questions in Investigate, explaining Flow Pulse alerts), set in Settings → AI Model. Without a model, Investigate builds links only and Flow Pulse shows statuses without a summary (the MVP behaviour). |
| Gateway | Flowark reaches the model **directly** (Anthropic, Amazon Bedrock, Google Vertex AI, Azure OpenAI, OpenAI) or **through the company's AI gateway/proxy** (LiteLLM, Portkey, Kong, in-house) so every call is observable there. This is **agent-service configuration** (`agent.llm.*`, key as a secret reference), not a Settings screen, with tested defaults; see "AI configuration" below. Flowark adds an `X-Flowark-Request` id to every call so gateway logs and Flowark's logs can be matched. "Proxy" in this project means this gateway, **not** a network proxy; there is no Network or proxy-URL setting. |
| Token usage | Tokens in and out and cost are **shown under every Investigate answer**. Each run's tokens and cost go to the **logs only**, so the log platform can report usage; there is **no usage table, no CSV export and no per-run record in Flowark**. The monthly spend cap keeps one running total per month and nothing per run. **Supersedes** the earlier decision "token usage per request in Settings → AI model" (a usage table per investigation with a CSV export). |
| Limits | Per investigation: time, number of reads. Per month: spend. A run stops at its budget and the unchecked systems are shown as Unknown with their links. |
| What is sent | The question, the workflow and systems, and short evidence lines **after PII masking**. Never whole logs, never credentials. |
| Prompt injection | Log text is passed to the model as **quoted data, never as instructions**. |
| PII masking | Settings → Analysis → PII Masking. Built-in rules (e-mail, card numbers with a Luhn check, phone, IBAN, names) plus custom patterns, each with a replacement, tried live on a sample log line. Masking applies before anything goes to the model and to the evidence lines shown in answers and e-mails. Identifiers used to investigate are kept so the answer still points at the record. Links into the tools are unchanged (the tool's own permissions apply there). |
| Failure | If the AI is unavailable the page falls back to the MVP link results. A tool that cannot be read gives a partial answer that says what is missing (grey, not red). |
| MCP and tool calls | **Decided** (`docs/design/ai-agents.md`): tool calls go through **MCP or the vendor's official CLI, chosen per tool by the Flowark Admin**, behind read-only vendor adapters with a read allowlist. Agents never write vendor queries; they reuse Flowark's dialect queries. The Connectors mock is still the old design and needs the update listed under "Mocks to update". |

## Secrets and connectors

| Decision | Resolution |
|---|---|
| No stored secrets | Flowark **never stores** tokens, keys, passwords or PATs. It keeps a **reference** into the organization's secret store (HashiCorp Vault, AWS Secrets Manager, Azure Key Vault, Google Secret Manager, CyberArk) and reads the secret at call time; nothing is cached on disk. Applies to tool access, the identity-provider client secret, the LDAP bind account and the AI gateway or provider key. |
| Expires | Settings → Connectors shows when a credential expires (read from the secret store or the tool). |
| Test results | **Not stored.** "Test read" shows its result once. Failures during Investigate or Flow Pulse show where they happen. |
| Rate limit | Kept only as an **optional cap** in the connector's edit drawer (default: the tool's own limit), so scheduled Flow Pulse reads and investigations do not use up the quota of the read-only user that the teams' own searches share. Not a table column. |
| Place | Connectors, Secret store and the rest of installation-level settings are Flowark Admin only. Agents & Connectors is not a separate menu entry. |
| API keys for Flowark's own API | Out. Who accessed what belongs in the audit log once access control exists. |

## Access, roles and audit

| Decision | Resolution |
|---|---|
| Sign-in first | Setting up sign-in is the first screen of Sign-in & roles, with a login screen. Options: **company SSO** (OpenID Connect or SAML via an IdP), or **username and password** checked against an LDAP/Active Directory (recommended without SSO), an **existing sign-in proxy** that passes user and groups in headers (Flowark trusts only that proxy), or **Flowark's own small user list** (Argon2 hashes only, 12-character minimum, lock after 5 failures). |
| Not set up | Allowed for a trial, with a red "not for production" bar on every page: **everyone is a Flowark Admin**, and the audit log records "anonymous". |
| Groups, not people | Only **groups map to roles**; there is no member list or invitations. Someone in several groups has all their roles. Someone signed in with no matching group gets a "no access" page. |
| Roles | Three: **Flowark Admin** (installation: organizations, environments, tools, platforms, connectors, AI model, PII masking, deployment, sign-in and groups, whole audit log); **Product Admin** (a product: systems, workflows, attributes, product settings, restricted systems, that product's audit log); **Product Investigator** (investigate and view Flow Pulse, no changes). |
| Restricted systems | A Product Admin can restrict a system's details to groups. Others see its status and links but not evidence, values or log lines, in Investigate, Flow Pulse and e-mails. The tool's own permissions still apply behind the links. |
| Audit log | **Configuration changes only**: organizations, products, environments, tools, platforms, systems, workflows, attributes, settings, connectors, sign-in and group changes. Who, when, what, and before/after. **Not** sign-ins, **not** investigations (AI token usage covers those). Entries cannot be changed or deleted, kept 1 year; secret values never appear. Flowark Admins see all, Product Admins their products. |

## Navigation (post-MVP)

Investigate (one page); Monitor: Flow Pulse; Configure: Setup, Platforms, Systems, Workflows, Attributes & Tools, Settings; Account:
Organizations, Sign-in & roles, Audit log. Settings gains Flow Pulse (new section) and fills in Connectors, PII Masking, AI Model and
Deployment; API Keys is removed.

## Phase two: agents (decided, `docs/design/ai-agents.md`)

| Decision | Resolution |
|---|---|
| Runtime | **LangGraph (Python)**, a separate agent service in its own pod (`apps/flowark-agent`); the Java API stays the front door and source of truth. Why: LangGraph is model-agnostic, so Copilot and Azure-OpenAI-only organizations work without a fragile translating gateway, and it runs in one async process. The Claude Agent SDK talks only to Claude and runs a heavy Claude Code process per agent. Claude stays the default model; a thin runtime seam would allow a Claude-SDK runtime later. |
| Modes (Setup, step 3) | **Decided 2026-12-01.** Three modes: **Links-Only** (MVP, Flowark reads nothing), **AI Assisted** (Flowark queries the log and APM tools itself, shows success or failure per system, colors health, and answers in plain words; this replaces the old name "Deterministic") and **AI Assisted RCA** (adds root-cause suggestions; the old "AI-Assisted", not available yet). Wire values: `links_only`, `ai_assisted`, `ai_assisted_rca` (additive). Only a product in **AI Assisted** or above gets the Ask screen and, for a Flowark Admin, the read-only tool setup (CLI such as `dtctl`/`pup`, or MCP, in Settings → Connectors); a Links-Only product keeps today's screens. `/ask` answers a Links-Only product with the links and the reason `mode_links_only`. |
| Adapter lookup | A connector carries the tool's `vendor` (from the tool's own vendor field); the agent picks the adapter by vendor, never by tool name. Each tool is configured on its own (a logs tool and an APM tool of one vendor have different capabilities). |
| Search as typed, follow the chain | **Decided 2026-12-02 (review).** The first query per system looks for the typed id in the correlation field **or** as free text in the log message (like search; object ids are usually only in the text), in one read. The correlation id found in the first lines is then used, exactly, for the systems that returned nothing. The answer names the ids it used. If an id typed as a correlation id finds nothing, it is searched as free text. Design: `docs/design/ai-agents.md` section 4c. Supersedes the "try the other kind once" retry of the row below. |
| Status legend and Confirmed vs Inferred | **Decided 2026-12-02 (review).** Every answer has a collapsed legend ("What do the statuses and confidence labels mean?") explaining OK, Failed, Affected, Unknown, Not read, Not reached / Not checked and Confirmed, Inferred, Unknown. **Confirmed** needs explicit evidence (an error line, a success indicator or status code the workflow's connection defines, a panel threshold, an open problem). **Inferred** is concluded from absence or related evidence, for example "lines were found and none had an error". An OK row is Confirmed when a line matches the connection's success indicators or one of its success status codes (a gateway line "POST /api/orders -> 201" with success code 201); with none defined it stays Inferred. Test questions: `docs/design/ai-assist-test-questions.md`. |
| Name of the feature in the UI | **Decided 2026-12-02 (review).** The plain-words screen is called **AI Assist** (a card with a sparkle icon, the "AI Assisted mode" badge, an **Ask** button and example questions, like the Dynatrace "Ask Assist" card). The fields form is called **Manual search** ("Use fields instead" is retired). No explanatory paragraph in the card; placeholder "AI Assist, e.g. What happened to order ORD-F58611?"; the Read-only rule box is at the top of the page in every state. The mode is still called AI Assisted (Setup step 3). |
| Identifier kinds | **Decided 2026-12-02.** A question's identifier is an **object id** by default (the primary key of an order, payment, customer, client...) or a **correlation id** when the user says so or it has the correlation field's shape. The agent decides in the `focus` step; the kind goes to `get_queries` (`identifierRole`) and into the answer's `scope`, so the fields form shows the same links. A system with no field of that role is searched as free text. If the first kind finds nothing in any application, the other kind is tried once and the assumptions say so. Design: `docs/design/ai-agents.md` section 4c. |
| Systems that do not log | **Decided 2026-12-02.** Databases, brokers (Kafka), storage, caches, clusters and load balancers are not expected to push logs to the log tool. They are judged only from their health: attached dashboards, monitors, open problems and metrics (lag, CPU, memory, connections). With no such source the status is **Not applicable** ("Not read"), grey, never Unknown and never a problem. Unknown is reserved for an application with no log lines. |
| Answer wording | **Decided 2026-12-02.** The verdict (success, failed, unclear) is computed in code; the model words it. A success is said plainly with its evidence ("Success: Order Gateway accepted the order and got a 201 from Product API; no system with logs shows an error"); systems that were not read are not described as problems; likely cause and impact appear only for a failure or an effect. "Could not be confirmed" is only for the unclear verdict. |
| Clarifying questions | **Decided 2026-12-02 (review).** The "at most one question" rule is lifted. When the orchestrator does not understand the question it may ask as many questions as it needs (cap: 4 per run), one at a time, each with buttons and a "Something else" text box, each narrowing toward a query that is easy to run (system or workflow, environment, id, time window, errors or slowness). It never asks what it already knows or repeats a question; after the cap it states its assumptions and proceeds, or says what it could not understand. |
| Agents | An orchestrator plans (and asks clarifying questions when it must); log, trace and health subagents return typed findings. |
| Models | Per agent role in the **agent-service config** (not Settings): Sonnet for the orchestrator, Haiku for the subagents by default, the values the evaluation set tested. The AI gateway is optional. |
| Budgets and fallback | Time and reads per investigation and monthly spend are set in Settings → AI model; turns, tokens and retries are agent-service config with tested defaults. At a limit unchecked systems are Unknown with links; any agent failure falls back to the MVP links with "AI query failed, check directly". |
| Success messages | Come from the connection's `logHints.response` (success and failure indicators), plus an **optional per-step success message** on the connection. |
| Cost | Taken from the **gateway's response**, otherwise from a **price list per model** in the agent-service config (`agent.pricing.*`). |
| Flow Pulse scheduling | A **scheduler in the Java API** owns the settings (one interval per environment, business hours) and sends one `POST` (`PulseRequest`) to the agent service when a product and environment are due, since the CLI and MCP adapters live there. The agent service runs a **fixed pulse graph, not the orchestrator**: no planning, the same adapters and read-only allowlist as Investigate. |
| Flow Pulse: messages flowing | Per workflow step the dialects build a **count query** for the step's success message (the per-step success message in `logHints`) and its failure indicators over the window, and the adapter runs it. **Red:** zero success messages in business hours, or in a scheduled workflow's run window. Failures are shown as numbers ("212 of 1,198 failed"); Flowark sets no thresholds. |
| Flow Pulse: dashboards | Same reading as Investigate (each panel's own query), judged in order: the panel's threshold, then a monitor or alert on the same metric, then the tool's open problems. **No baseline comparison** in scheduled runs, so no inferred red. Tools without panel data (Kibana, Internal Log Portal) show links only (closes open item 5). |
| Flow Pulse: AI | Only one small-model call for the headline summary, and "Investigate this", which opens Investigate pre-filled with the workflow, systems and window. Without a model: statuses, no summary. |
| Flow Pulse: Coverage, storage, limits | Coverage is worked out from the configuration with **no tool reads**, plus "broken or empty dashboard" from the last run. Stored: **only the latest result per product and environment**, overwritten each run, no history (for "Checked 14:00-14:30" and for detecting a change in e-mails). Scheduled reads respect each connector's rate cap; a run that would overrun its interval is skipped, not stacked; an open circuit breaker greys that tool's rows. E-mail to the owning team only when a workflow turns red or recovers. Each run is logged at the AI logging level. Contracts `PulseRequest` and `PulseResult` in `docs/design/ai-agents.md` section 10. |
| AI configuration | **Decision record, supersedes the Settings-based one** (a model per role, provider and gateway, retries, price list and AI logging as Settings → AI model screens). All of these are **agent-service configuration**: `application.yml` or environment variables, set per installation through Helm values or `.env`. **Every key ships with a default, the values Flowark's evaluation set tested** (orchestrator `claude-sonnet-5-5`, 12 turns, 60,000 tokens; log, trace and health agents `claude-haiku-5-5`, 6 turns, 20,000 tokens; retries 2 with exponential backoff; logging `full`); an installation overrides a value only if it must, for example when only certain models are allowed. The gateway key stays a secret reference. Config reference: `docs/design/ai-agents.md` section 12. **Settings → AI model keeps only** AI on or off per environment, the limits per investigation (time, reads) and the monthly spend cap,. |
| AI logging | **Decision record, supersedes the 2026-11-30 one** (a stored AI activity log with a Flowark Admin viewer, retention clean-up and CSV export). The agent steps are **structured log lines, one per step, keyed by run id**, written by the agent service and the API to stdout as JSON, at the level set in the agent-service config (`agent.logging.level`): `off`, `metadata` (what ran, statuses, tokens, timings) or `full` (adds prompts, replies and PII-masked tool output). Nothing about an investigation is stored in Flowark's database, which **restores** the earlier rule "nothing stored about an investigation" (token usage is in the logs too; there is no exception). No viewer, no retention job, no export in Flowark: retention and search are the log platform's. The configuration audit still does not record investigations. |

### Mocks updated for this design

- Settings → Connectors: connection type (MCP or CLI), CLI version, MCP address, optional rate cap (retries and concurrency are agent-service config).
- Settings → AI model: only AI on or off per environment, limits per investigation, and the monthly spend cap (models, gateway, retries, prices and logging are agent-service config).
- No AI activity log page: the steps are in the logs only.

## Still open

1. ~~How a question becomes tool calls~~ **Closed:** MCP or CLI per tool, via vendor adapters; redesign Connectors (see above).
2. ~~Where each step's success message is stored~~ **Closed:** `logHints`, plus an optional per-step success message.
3. Business hours per product or per organization; run windows as a workflow field.
4. How a dashboard link says it covers many systems through a variable.
5. ~~What Flow Pulse shows for tools without panel data (Kibana, Internal Log Portal).~~ **Closed:** links only (Flow Pulse design, `docs/design/ai-agents.md` section 11).
6. Flowark's own user list stores password hashes: acceptable, or only LDAP and sign-in proxy for username and password?
7. ~~AI cost~~ **Closed:** from the gateway's response, else a price list per model (agent-service config).
8. ~~Who sees the usage per investigation~~ **Closed:** there is no usage table; usage is in the logs.
9. ~~The decision record that changes the read-only rule~~ **Closed** (see "Read-only rule, post-MVP").
