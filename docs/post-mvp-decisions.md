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
| Sessions | Out. Flowark is not a tool for keeping past investigations (no save, share, resume or notes). Nothing is stored about an investigation except the AI token usage and what the audit rules below allow. |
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
| Records to update | `CLAUDE.md` and `docs/decisions.md` still say "never call the tools". **Open:** a decision record in `decisions.md` that replaces the line before anything post-MVP is built. |

## AI use

| Decision | Resolution |
|---|---|
| Opt-in | AI is opt-in per environment and per use (questions in Investigate, explaining Flow Pulse alerts), set in Settings → AI Model. Without a model, Investigate builds links only and Flow Pulse shows statuses without a summary (the MVP behaviour). |
| Gateway | Flowark reaches the model **directly** (Anthropic, Amazon Bedrock, Google Vertex AI, Azure OpenAI, OpenAI) or **through the company's AI gateway/proxy** (LiteLLM, Portkey, Kong, in-house) so every call is observable there. For a gateway: URL, API style (OpenAI-compatible, Anthropic Messages, Bedrock), model name at the gateway, key as a secret reference, extra headers; Flowark adds an `X-Flowark-Request` id to every call so gateway logs and Flowark's records can be matched. Data region and model choice are then the gateway's job. "Proxy" in this project means this gateway, **not** a network proxy; there is no Network or proxy-URL setting. |
| Token usage | AI token usage is **reported for every investigation**: tokens in and out and cost under each Investigate answer, and a usage table per investigation (when, who, product, question, tokens, cost, request id) with a CSV export and a monthly total in Settings → AI Model. |
| Limits | Per investigation: time, number of reads. Per month: spend. A run stops at its budget and the unchecked systems are shown as Unknown with their links. |
| What is sent | The question, the workflow and systems, and short evidence lines **after PII masking**. Never whole logs, never credentials. |
| Prompt injection | Log text is passed to the model as **quoted data, never as instructions**. |
| PII masking | Settings → Analysis → PII Masking. Built-in rules (e-mail, card numbers with a Luhn check, phone, IBAN, names) plus custom patterns, each with a replacement, tried live on a sample log line. Masking applies before anything goes to the model and to the evidence lines shown in answers and e-mails. Identifiers used to investigate are kept so the answer still points at the record. Links into the tools are unchanged (the tool's own permissions apply there). |
| Failure | If the AI is unavailable the page falls back to the MVP link results. A tool that cannot be read gives a partial answer that says what is missing (grey, not red). |
| MCP and tool calls | **Open.** How a question becomes tool calls (an MCP server per tool, direct APIs, or both) is not decided. The Connectors screen is **provisional** until it is, and should be redesigned then. |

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

## Still open

1. How a question becomes tool calls (MCP or other); redesign Connectors then.
2. Where each step's success message is stored (a field next to the connection's log hints?) and who fills it (onboarding prompts, a Coverage suggestion, by hand).
3. Business hours per product or per organization; run windows as a workflow field.
4. How a dashboard link says it covers many systems through a variable.
5. What Flow Pulse shows for tools without panel data (Kibana, Internal Log Portal).
6. Flowark's own user list stores password hashes: acceptable, or only LDAP and sign-in proxy for username and password?
7. AI cost: from the gateway's response or from a price list in Flowark.
8. Who sees the usage per investigation (Flowark Admins only, or Product Admins for their product).
9. The decision record that changes the read-only rule (see above).
