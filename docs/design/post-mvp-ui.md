# Post-MVP UI (designed; partly built)

**Status (2026-12-04):** built in 1.0.0:
- AI Assist (the Investigate question);
- Settings → Connectors;
- Settings → AI Model.

Still mocks only:
- Flow Pulse;
- Sign-in & roles;
- the audit log;
- PII masking;
- Deployment settings.

Mocks: `docs/wireframes/flowark-post-index.html` links every page and state. Sources are in
`docs/wireframes/src/post-*.template.html` with the shared `post-mvp.css` / `post-mvp.js`; rebuild with
`python docs/wireframes/src/build-mocks.py`. The Investigate topology, icons and links are captured from the app mock
(`post-investigate.data.js`), so the pages show the real app. Nothing here is in `apps/` yet; the app mock is updated
only once the designs are confirmed.

## Pages

| Page | Mock | What it is |
|---|---|---|
| Investigate | `flowark-post-investigate.html` | **AI Assist** card (sparkle icon, "AI Assisted mode" badge, Ask button, example chips; the fields form is **Manual search**): ask in plain words. Flowark finds the workflow, checks every system read-only and answers: OK or failed per system, the error, the likely cause, the evidence and its source. Tool links stay in every row. Incident summary in a drawer (copy only). AI token usage under every answer. |
| Flow Pulse | `flowark-post-pulse.html` | Health of the product on a schedule: success messages flowing per workflow in the logs (none in business hours = red) and a one-line summary of the teams' own dashboards, shared dashboards included. Coverage tab: suggestions only (missing success messages, message-flow views, SLO/SLA dashboards, alerts, status links). |
| Settings | `flowark-post-settings.html` | Product, Teams, Flow Pulse (one row per environment, business hours, who is told), Connectors (secret-store references only), PII masking, AI model (AI on or off per environment, limits, monthly spend), Deployment. |
| Sign-in & roles, Audit log | `flowark-post-enterprise.html` | Sign-in first (SSO; username/password via LDAP, an existing sign-in proxy or Flowark's own list; or not set up, with a not-for-production warning), sign-in screens, groups to three roles, restricted systems. Audit log of configuration changes only. |

## Decisions taken in review

- When AI Assist does not understand the question it **asks you**, one question at a time with buttons and a "Something else" text box ("Question 2 of up to 4"), like the settlements example in the mock (state "Needs a detail"); your earlier answers stay visible as chips. It asks until it can run a query that is easy to run, up to 4 questions, then states its assumptions or says what it could not understand.
- The natural-language question lives inside Investigate as the **AI Assist** card; the agents behind it are not shown. The fields form is called **Manual search**. The card has no explanatory paragraph and its placeholder says "AI Assist, e.g. What happened to order ORD-F58611?" (never "ask anything about your data": that sounds like AI reads the data); the **Read-only** rule box sits at the top of the page, above the card, in every state. A system that does not log (database, broker, storage) shows a neutral grey **Not read** row with "No logs for this system. Attach a system dashboard to see its health.", and a success is stated as a success (state "Answer: success" in the mock). The summary names the ids that were searched ("searched order id ORD-F58611 and followed correlation id ui-zfsjp8yt").
- No Sessions and no separate Dashboard: Flowark does not keep past investigations; Flow Pulse is the only Monitor page.
- Flowark sets no thresholds. Red and amber come from the tools' own alerts and panels; message flow is red when a step logged no success message in the period during business hours.
- Coverage suggestions are not tracked (no done/dismissed) and carry no exports: they say what is missing, not how to build it.
- Check frequency is a list of environment rows in Settings, so a new environment needs no UI change.
- Flowark never stores tool tokens, passwords or keys, only references into the organization's secret store; test results are not stored.
- "Proxy" means the company's AI gateway in front of the models.
- Only groups map to roles. Roles: Flowark Admin (installation, organizations, tools, environments, platforms, connectors, AI model, PII masking, deployment, sign-in), Product Admin (product, systems, workflows, attributes, product settings, restricted systems), Product Investigator (investigate and view, no changes).
- The audit log records configuration changes only, not sign-ins or investigations. AI token usage is shown under each answer and goes to the logs.

## How the read-only, links-only rules carry over

Post-MVP Flowark reads the tools (log searches, traces, monitors, dashboard panels, status pages) with read-only
access chosen per tool; a tool without read access keeps the MVP links. Flowark refuses a credential that can
write, never acknowledges, closes or creates anything in a tool, never sends test traffic, and passes log text to the
model as quoted data after PII masking. Sending messages (Slack, PagerDuty) is a separate connector, off by default.
`CLAUDE.md` and `docs/decisions.md` still say "never call the tools"; that line needs a decision record before any
of this is built.

## Open questions

1. **How a question becomes tool calls** (MCP server per tool, direct APIs, or both). The Connectors screen is provisional until this is decided.
2. **Success messages per step.** Flow Pulse needs one success message per step of a workflow. Is it a new field next to the existing log hints on a connection, and who fills it (onboarding prompts, the Coverage suggestion, by hand)?
3. **Business hours and run windows.** Per product or per organization? Run windows for scheduled workflows (Nightly Settlement Report) would be a new workflow field.
4. **Shared dashboards.** How a dashboard link says it covers many systems through a variable (`service=$service`), so Flow Pulse reads it once per system.
5. ~~**Reading dashboards.** Grafana, Datadog, Dynatrace and CloudWatch expose panel data; Kibana and the Internal Log Portal may not. What Flow Pulse shows for those (links only, or log searches instead).~~ **Closed:** tools without panel data show links only (`docs/design/ai-agents.md` section 11).
6. **Flowark's own user list** stores password hashes. Acceptable next to the "no stored secrets" rule, or only LDAP / sign-in proxy for username and password?
7. **AI cost.** Taken from the AI gateway's response, or computed by Flowark from a price list per model?
8. ~~**Who sees the usage per investigation**~~ **Closed:** there is no usage table; usage is in the logs.
9. **Backend.** None yet: `flowark-app-mock-post-mvp-ui.html` (built with `npm run build:mock-post`) shows the screens on demo data. Its answers, statuses and audit entries are canned; the backend design comes next and will differ from today's API.
