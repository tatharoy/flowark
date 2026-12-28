# CLAUDE.md — flowark-web

React 18 + Vite + TypeScript single-page app for the Flowark API. It is built from the MVP wireframes (v7) with the
product definition model applied (platforms, typed attributes, regions, embedded dashboards, configuration document).

## Run

```bash
cd apps/flowark-web
npm install
npm run dev        # http://localhost:5173, proxies /api to http://localhost:8080
npm test           # Vitest + Testing Library (unit, component and MSW integration tests)
npm run e2e        # Playwright against the real API (starts API on 8081 and the app on 5174 unless running)
npm run build      # type-check and production build into dist/
npm run build:mock # one-file app mock: docs/wireframes/flowark-app-mock.html (no backend needed)
```

Start the API first (`./gradlew :apps:flowark-api-service:bootRun`); the seeded demo products appear in the product picker.
Set `FLOWARK_API_URL` to proxy to another API address.

## Rules

- **Port 5173 on purpose**: the API's CORS allow-list is `flowark.cors.allowed-origins` (default `http://localhost:5173`). Another
  port makes POST/PUT/DELETE fail with a bare 403. Change both together.
- All server calls go through `src/api/client.ts` (`ApiError` carries the error envelope) and the TanStack Query hooks in
  `src/api/hooks.ts`. Mutations invalidate the related query keys (`['product', id, name]`).
- `src/api/types.ts` mirrors the `flowark-model` DTOs (camelCase, lowercase enum values). Update it when the model changes.
- Pages: `Investigate`, `Setup` (5 steps: Set up with AI, Product, Mode, Tools, Summary), `Platforms`, `Systems`, `Workflows` (definitions + topology), `Settings`
  (Essential: Product, Environments, Teams with e-mail; Analysis and Advanced greyed as post-MVP), `Organizations`
  (`OrganizationsPage`: create an organization, manage the environments and tools it owns, and create products in it —
  the only place products are created). There is no Dashboard Links page: dashboards are embedded and edited on
  platforms, systems and workflows.
- Environments and tools belong to an organization, shared by its products; `/products/{id}/environments` and `/tools`
  (`useEnvironments`/`useTools` etc.) are unchanged and still return the ones this product uses, so Setup, Settings and
  every other page needed no change. `useProductScope`/`useUseEnvironment`/`useUseTool`/`useStopUsingEnvironment`/
  `useStopUsingTool` back the Organizations page and any future per-product "which ones do I use" screen.
- `App.tsx` shows a bootstrap shell with only `OrganizationsPage` when `useProducts()` loads zero products (a fresh
  deployment with no organization or product yet); otherwise the normal `ProductProvider` + `Sidebar` + routes.
- Buttons: steps and editors use `StepActions` (Back, Save, Save and continue); table rows use `RowActions` icon buttons.
- Setup steps live in `src/pages/setup/` (`StepLoad`: product JSON with the readable/raw schema view; `StepProduct`: environments and teams as tags; `StepTools`: tool table, address modes same / prod+non-prod / per environment, link template preview; `StepAttributes`: sample paste or template library, layer review, environment-specific field table saved as product attributes). Tools and environments are saved through their own APIs; the wizard state only mirrors name, vendor, default address and category.
- Tool rows keep the address mode in `metadata.addressMode` and are built only from fresh (not cached) data, so a saved mode reopens as saved.
- Product JSON load/validate/apply is `components/ConfigurationApply` (Setup step 1); `SchemaDrawer` explains the format from `GET /api/v1/schemas/product-definition` (needs `Accept: application/schema+json`).
- Workflows: definition cards, `AiPromptCard` + `ImportWorkflowCard` (preview, optional creation of missing systems), `TopologyGraph` (layered left to right, scrolls horizontally).
- Reusable editors: `AttributesEditor`, `DashboardsEditor`, `MetadataEditor` (and `PlanViewer` for configuration plans).
  Use the `clean*` helpers before sending, they drop empty rows.
- Wizard progress is the furthest step reached (`SetupPage.persist`); steps 5 and 6 collect nothing, so moving to the summary
  saves step 6. The API rejects Finish when the saved step is below 6.
- The log-sample helper (`utils/suggest.ts`) only proposes attribute layers; nothing is saved without confirmation.

## Tools editor and environments (organization screens)

- `ToolsEditor` (Organizations > Tools): the radio button in front of a row picks the tool the "Configure a tool" card shows and
  that **Save tool** saves; there is no checkbox and no "Tool to configure" dropdown. A new tool picks its **Vendor** from a select
  (dialect vendors plus "Other (custom link template)"); a built-in vendor fills the name and clears the template, a custom one gets
  a starting template from its purpose (`defaultTemplate`) that is never written over a template the user typed.
- The purpose select always has the six choices of `PURPOSES` (Log aggregator, Monitoring (APM) only, APM and traces, Traces only,
  Metrics / dashboards, Other); `purposeOf` never returns a "Custom: ..." entry, and a save that did not touch the purpose keeps the
  tool's stored links. A built-in vendor offers only the purposes its dialect has links for; a custom vendor offers all six.
- A saved tool is **read only** (name, purpose, default address, vendor, address mode, template) until **Edit** (pencil, next to delete)
  is pressed on its row; then everything is editable, including the vendor, and **Save tool** returns it to read only (**Cancel edit**
  restores the stored values). `ToolRow.editing` carries that; a tool that is not saved yet is always editable.
- For a vendor with a built-in dialect the "link" section does not ask for a template: it shows the dialect's own example links for the
  chosen purpose (from `GET /catalog/dialects`, which reads each dialect file's `v<major>.examples.yaml`; the examples of the hosting
  detected from the address, see below), rebuilt on the
  tool's address; a custom template is an optional override under "Use my own link template instead".
- **Hosting** (SaaS or self-hosted) is detected from the address, never chosen: `detectHosting` applies the catalog's
  `DialectInfo.hostings` patterns with the API's rule (first match, newest dialect file first, else the default hosting). The form
  shows the label ("Dynatrace SaaS", "Dynatrace Managed (self-hosted)"), its note, the link kinds it cannot build, and a label per
  environment whose own address is hosted differently. No dialect version is ever shown.
- An environment form has one **Save**, which closes the form (Edit on the row reopens it, "+ Add environment" starts a new one).
- `api/client.ts` logs every failed call to the console (`[flowark] POST /path -> 500: message (request id)`) and `ApiError.requestId`
  is the `X-Request-Id` the API returned, shown by `ErrorAlert`; the same id is in the backend log line.

## Tests

`npm test` runs unit and component tests with the global `fetch` replaced by `mockApi` (`src/test/helpers.tsx`); no server
is needed. Names use `shouldXxx`. Add a test for every new page behaviour and every bug fixed.

## Mock build (`npm run build:mock`)

One self-contained HTML file, `docs/wireframes/flowark-app-mock.html`, that is the real app running on recorded demo data,
so the mock always matches the app. Share or open it with no backend.

- `vite build --mode mock` sets `MOCK` (`src/design/mode.ts`): a hash router, the in-browser API (`src/mock/install.ts`,
  answers every call from `src/mock/recorded.json`, keeps edits in memory until reload) and a ribbon saying it is a mock.
- Every screen, including Attributes & Tools and the Investigate results, is now the real page; the mock only replaces the API.
  Variants (Errors only, Show anyway, topology per environment, attribute views, detection of the starter samples) are
  recorded by `scripts/record-mock-data.mjs`; attribute changes are accepted but not kept.
- Refresh the data after API or seed changes: start a fresh API with the demo seed, then
  `npm run record:mock -- http://localhost:8080` (writes `src/mock/recorded.json`), then `npm run build:mock`.
- `npm run build:mock` also regenerates the static design pages via `docs/wireframes/src/build-mocks.py`.

- **Fakes of the MVP mock** (`DESIGN` in `src/design/mode.ts`, `--mode mock` only): `src/design/prompts/api.ts` (with `convert.ts`) answers the prompt
  library, query convert and test, connections, AI model and Ask calls behind the real API paths, so the real screens run unchanged. The query
  examples in the "From a query" form show in mock builds only. Nothing under `src/design` or `src/mock` is in the production bundle.
- The mock opens on ShopFlark Dynatrace (`src/mock/shopflark.json`), added only in the mock build, so tests keep `recorded.json`. The header of
  `scripts/record-mock-data.mjs` says how to record it again; always use a made-up Dynatrace address.

## Post-MVP mock (`npm run build:mock-post`)

`docs/wireframes/flowark-app-mock-post-mvp-ui.html`: the same app plus the designed next-level screens, on demo data. **No backend exists for
these screens yet**: it is a design mock, not an implementation, and its API will differ from the current one.

- `vite build --mode mock-post` sets `POST_MVP` (`src/design/mode.ts`, `MOCK` is true too). Everything new is under `src/post/` and loaded
  lazily behind `POST_MVP`, so the MVP app and `npm run build:mock` behave as before. Hooks into existing files are small and
  optional: the Ask panel on `InvestigatePage`, the extra Settings sections, the Monitor and Account menu entries, three routes
  (`/pulse`, `/access`, `/audit`) and, in the Investigate results, an optional `findings` prop (a Status column and a coloured topology).
- Screens: Investigate in plain words (`AskPanel`: canned answers, real topology and links), Flow Pulse, Settings (Flow Pulse, Connectors,
  PII masking, AI model, Deployment), Sign-in & roles, Audit log (configuration changes only). The ribbon's "Demo as" and
  "Sign-in" pickers switch the role (Flowark Admin, Product Admin, Product Investigator) and the sign-in state to show permission states.
- Agent screens (design in `docs/design/ai-agents.md`): Settings → Connectors (`ConnectorsPost`: MCP or CLI per tool, secret reference, capabilities, retries, circuit breaker), Settings → AI model (`AiModelPost`: AI on/off per environment, limits per investigation, monthly spend; models, gateway, retries, prices and logging are agent-service config, not UI), and, in Investigate, the `lag` answer (dashboard finding, external system with Contact block, Not checked) and the fallback "AI query failed, check directly" (ribbon picker "AI: Unavailable").
- Design notes: `docs/design/post-mvp-ui.md`; static design pages with every state: `docs/wireframes/flowark-post-index.html`.

## Ask in plain words (real, agent-driven Investigate)

- Against a real API, `InvestigatePage` shows `components/ask/AskPanel` by default (question box, environment and time selectors, example
  chips, "Use fields instead"); `/investigate?mode=fields` shows the fields form (tests and e2e use it) and the form has "Ask in your own
  words instead". In `MOCK` builds the fields form stays the default and mock-post keeps its canned `post/AskPanel`.
- `api/ask.ts` streams `POST /products/{id}/ask` (fetch + `ReadableStream`, `parseSse`), `answerClarification`, `cancelAsk`; `api/askTypes.ts`
  mirrors the `flowark/v1` events. `components/ask/askState.ts` is the reducer (plan, one row per `system_result`, clarify, answer, usage,
  fallback, error) and the status/confidence mapping; `ask.css` carries the status language (also defined in `post/post.css` for the mocks).
- The fallback event renders the API's MVP links result with `InvestigationResults` under "AI query failed, check directly".
- Modes (`utils/investigationMode.ts`): Links-Only, AI Assisted (`ai_assisted`, unlocks Ask and the agent settings) and AI Assisted RCA (not
  available yet). Setup step 3 saves the product's mode; `readsTools(mode)` gates the Ask panel and the two Settings sections below.
- **Settings → AI Model** (`components/settings/AiModelSection.tsx`, `GET/PUT /organizations/{id}/ai-model`): AI on/off per environment (off until
  switched on), limits per investigation (time 5-600 s, reads 1-500), monthly spend cap (empty = no cap) and the read-only running total. It says
  that models, gateway, retries, prices, concurrency and the logging level are agent-service configuration. **Settings → Connectors**
  (`ConnectorsSection.tsx`, `/organizations/{id}/connectors`): one row per organization tool; the drawer sets CLI or MCP, version or address,
  the secret *reference* (never a token; the API's 400 for a token-looking value is shown), the allowed reads (defaults per vendor,
  Dynatrace all six), optional rate cap and searches at a time, Save, Remove and **Test read** (result shown once, not stored). A Links-Only
  product sees `SwitchModeNote` (link to Setup step 3) instead. Both are real only when `!MOCK`; the mock builds keep their own canned sections.
- The Ask answer has an **Incident summary** drawer (`IncidentSummary.tsx`, text from `incident.ts`): editable title and text, Copy and Download
  as Markdown, nothing is posted. Fallbacks `ai_disabled`, `not_configured`, `spend_cap_reached` and `mode_links_only` show an explanation with a
  link (Settings → AI model / Connectors, Setup step 3) instead of the red "AI query failed, check directly" banner, which stays for agent failures.
- **Result layout (M2d):** a finished run shows the summary card on top (headline, cause, impact, "AI: tokens in/out cost", follow-ups, Incident
  summary), then the same per-system table as the fields form. The `answer` event carries an optional `scope` {identifier, workflowId, systemId,
  environmentId, window{from,to}} (`AgentScope` in `api/askTypes.ts`); when it names something the panel POSTs the same `/investigations` request the
  fields form would (`investigationBody`: identifierRole correlation_id, window as timeFrom/timeTo) and renders `InvestigationResults` with
  `findings` mapped from the answer rows by system name (`toFinding`: Status + Confirmed/Inferred chip, ONE line, source chips, evidence, contact
  block), so each system shows its status AND the original logs, health, trace and dashboard links. Agent rows the investigation does not list
  appear under "Also checked by the agent". No scope (e.g. "are my platforms OK?"): the own table plus "Links need an identifier, a workflow or a
  system". A system seen by several signals keeps its best row (priority failed, affected, ok, not_applicable, unknown, not_reached, not_checked).
- **One line per system:** rows show only `summary` cut at 140 characters (`oneLine`, full text in the title; the reason and check error are not
  appended, a check error is a small muted note); the incident summary drawer keeps the detail.
- **Not read (M2e, design `docs/design/ai-agents.md` section 4c, PR-19):** status `not_applicable` is a database, broker, storage, cache... judged from
  dashboards with none attached. It renders as a muted "Not read" (`Finding.st` `na`, `.st.na`, no confidence chip, the agent's one line
  "No logs for this system. Attach a system dashboard to see its health."), is neutral in the topology, and is never Unknown, never a problem in the
  summary, and never counted as a problem in the incident draft (listed under "Not read").
- **Identifier kind:** the answer's `scope.identifierRole` (`object_id` or `correlation_id`) is what `investigationBody` sends as `identifierRole` to
  `/investigations` (correlation_id when absent) and what the "object id" / "correlation id" chip says, so the links are the fields form's for the same kind.
- **Verdict:** `Answer.verdict` (`success`, `failed`, `unclear`) colours the card (`verdictClass`: green, red, amber when only systems are affected, grey);
  without a verdict the rows decide as before. A success has no Likely cause/Impact block when the agent sends none. The incident draft for a success
  starts "No failure found." then "Checked: ..." and lists not-read systems under "Not read".
- **AI Assist card (M2f, as in `docs/wireframes/flowark-post-investigate.html`)**: the question box is the **AI Assist** card (sparkle icon, "AI Assisted mode" badge, an **Ask** button with a sparkle, the six example chips, "Manual search" at the right); the fields form is **Manual search** and its way back is the "AI Assist" link. The placeholder is "AI Assist, e.g. What happened to order ORD-F58611?"; there is no helper paragraph. The **Read-only** rule box is the first element of the panel (under the page title, above the card) in every state. After an answer the results summary says "AI Assist searched: env, window, workflow, id kind, id" and "and followed correlation id X" when `scope.correlationId` exists (`RequestView.assist`).
- **Links call after an answer**: `investigationBody(scope)`: `scope.identifierRole` `correlation_id`/`object_id` is sent as `identifierRole`; `any` or missing is sent as `searchAnywhere: true` (new optional field of `InvestigationRequest`). Tests: `components/ask/aiAssist.test.tsx`.
- Not in this slice: region choice.
- Tests: `components/ask/ask.test.tsx` (SSE parser, reducer, panel with a streamed fake answer, clarification, fallback, cancel),
  `components/ask/askVerdict.test.tsx` (Not read rows, merge priority, identifierRole in the request and chips, verdict styling, success without cause, incident draft for a success), `components/ask/askResults.test.tsx` (summary on top, status plus links per system, PARITY with the fields form for the same scope, agent-only rows, no scope, one-line cut), `components/ask/incidentFallback.test.tsx` (fallback help, incident draft, copy, download), `components/settings/agentSettings.test.tsx`
  (AI model and Connectors sections, mode gate, validation, API errors, Test read, Remove).

- **Several clarifying questions** (M2h): the agent may ask up to 4 per run (`Clarification.index/max/allowText`). Each `clarify` event replaces the pending question
  ("Question 2 of up to 4", buttons, and a "Something else" text row when `allowText`: sent as `optionId` `other` with `text`, max 300 characters, Enter or Send,
  blank disabled); `AskState.history` keeps the answered questions as "You answered: ..." chips while the run continues; the working card says
  "Waiting for your answer" and Cancel stays available. Tests: `components/ask/askClarify.test.tsx`.

## Prompt library (saved prompts)

Contracts: `docs/design/saved-prompts-contracts.md`; behaviour: `docs/design/saved-prompts-and-dynatrace-mcp.md`.

- `components/ask/AssistPanel.tsx` is AI Assist: it wraps `AskPanel` (through `extend`) with favorites, the blanks in the question box, **Save as a prompt**,
  `PromptLibrary`, `QueryForm` / `QueryDrawer`, `QueryAnswer` (a saved query's result, status `info`) and `ChecksTable` (combined questions).
  `prompts.ts` holds the blanks and turning a question into a prompt (same id rules as the agent's `identifier.py`).
- Saved prompts need a Dynatrace logging and a Dynatrace APM tool (otherwise a message and the plain panel) and one Dynatrace connection (otherwise connect first).
- A question made from a prompt is sent with `promptKey`, `promptValues`, `workflowId`, `systemId`, `identifier`; **Edit the words** drops them.
- A prompt is addressed by its string `key`. The words for a query come from `POST /prompts/convert`; the web app never writes them.
- Connectors: the Dynatrace MCP address is filled in from the organization tool's address (`dynatraceMcpUrl`), and a tick copies the connection to the other Dynatrace entry.
- Tests: `components/ask/savedPrompts.test.tsx` (against the contract), `design/prompts/prompts.test.tsx` (the mock's fakes).

## Integration and end-to-end tests

- `src/integration/*.test.tsx`: the whole app (`App`) against a fake backend that answers from `src/mock/recorded.json` (real API
  answers). MSW (`src/test/server.ts`) intercepts the requests at the network layer, so the fetch client, query cache and routing
  run as in the browser; `sent` records what the page asked. Re-record after API or seed changes (see Mock build). Run with
  `npm run test:integration`.
- `e2e/*.spec.ts`: Playwright (Chromium) against the real API with the seeded demo (`npm run e2e`; needs Playwright 1.56 or newer on
  Node 24, older versions hang). Tests create their own data with unique names and clean up. Selectors use roles and exact label
  names (`getByRole('combobox', { name: 'Workflow', exact: true })`): `getByLabel` text includes the options of a wrapped select.
  If Playwright's own `webServer` spawn fails on Windows (`'.' is not recognized...`), start the API (8081, with
  `--flowark.cors.allowed-origins=http://localhost:5174`) and the web app (`npm run dev -- --port 5174 --strictPort`)
  yourself first; Playwright then reuses them.
- `src/integration/organizations.test.tsx`: the Organizations page, including that the mock's single synthetic
  "Default organization" merges the recorded demo products' environments and tools by name, the same way the real V9
  migration would. `mock/install.ts` has no recorded organization data (it predates organizations), so it synthesises
  one from each product's own `/environments`/`/tools`; an item added straight to the organization (not through a
  product) is kept in `extraDefaultEnvironments`/`extraDefaultTools` since no product's list can hold it. Query a
  possibly-ambiguous name (it can appear in both the sidebar's product picker and a table) with `within(table)`.

## JSON definitions and platforms (v0.7)

- Platforms, Systems, Workflows and the organization's Platforms tab each offer `Add: Manual | Upload JSON` and, per row, `{ }`
  Edit as JSON (`components/JsonDefinition.tsx`: `JsonUploadCard` laid out like the product definition, `JsonItemEditor`; hooks
  `useAllDefinitions`, `useItemDefinition`, `useValidateDefinition`, `useApplyDefinition`). A product page offers JSON only for
  private platforms. Platform ownership shows as an owner badge; delete means "remove from product" for a shared platform.
- `e2e/crud.spec.ts` covers create, view, update and delete of organizations, environments, tools, platforms, systems,
  workflows and products from the UI against the real API. Keys of item JSON follow the product schema (`environments`, `platform`).
- The `key` of a settings section is the product id: a form that outlives a product switch would send the old product's defaults.

## Entry types and protocols (v0.9)

- A workflow entry point has a `type` (`ENTRY_TYPES` in `api/types.ts`: http, grpc, soap, graphql, websocket, message,
  schedule, event, file, database_trigger, manual). The workflow form shows the method only for http, and the endpoint
  label and placeholder follow the type. Show entries with `entryLabel()` (`POST /payments`, `schedule 0 2 * * *`).
- Protocols are grouped (`PROTOCOL_GROUPS`) and classified by `protocolFamily()` (api, messaging, database, cache, storage,
  file, other). Topology wording (`unitOf`, `detailOf`) and Investigate use the family, never a hard-coded list.

## Set up with AI (Setup step 1, v1.0)

- `components/DiscoverWithAi.tsx`: `SetupWithAi` (the whole of Setup step 1) and `saveFile`. One prompt, `product-discovery`
  (`useOnboardingPrompts()[0]`), for three assistants picked with tiles (`icons/assistants.tsx`: GitHub Copilot and Claude from
  simple-icons, a drawn cube for Cursor): the buttons and the "Run it on your repositories" instructions follow the tile. Copy and
  download fetch the files on click through `api.text` / `api.blob` (`/copilot`, `/cursor`, `/claude`; no query cache). "Download
  context" is the product's configuration export saved as `flowark-context.json`.
- Step 3 of the card, "Bring the result back", is `ConfigurationApply` (its `title` and `lead` props): the assistant's one file,
  `flowark-product.json`, goes through Validate, Dry run and Apply.
- There is **no** AI card on Platforms, Systems or Workflows (`shouldNotOfferAiDiscoveryOnThePlatformsSystemsAndWorkflowsPages`).
- The mock serves the list, the Copilot and Cursor files and the zip from `recorded.json` (`mock/install.ts`, `record-mock-data.mjs`).
- Tests: `pages/discoverWithAi.test.tsx`, `e2e/onboarding.spec.ts`. Decision: `docs/decisions.md` "One product discovery prompt".

## Mode default and Attributes & Tools as one page (v1.0)

- A new product starts in AI Assisted; Setup step 3 shows AI Assisted first (MVP, Default), Links-Only as "No data read". The mode is
  saved on the product by step 3; Finish setup no longer touches it.
- **Attributes & Tools is one page, no tabs** (`pages/AttributesPage.tsx` holds the environment, look-back, the open system and the
  check results; parts in `pages/attributes/`):
  - `SystemList`: every system with what the check found per log tool (Not checked yet, Logs found with the count, Nothing found,
    Failed, Not checked with the reason), **Check all systems** (`checkSystemAttributes` once per system, three at a time, Stop,
    never cached), the tally, "Only problems", and a first row "Common to every system". After a run the first system with a
    problem opens. A Links-Only product sees a note instead of the check (link to Setup step 3).
  - `SystemDetail`: the system that is open. The simple `AttributeTable` (the values that win, "Set on": This system, Platform: AKS,
    Product; edit, remove, Add attribute), the search Flowark runs per log tool with its result and Check again, the `SampleBox`,
    and **More** (a `<details>`): tool, workflow, region, search by identifier, every stored value by layer
    (`attribute-rows-detailed`), Effective fields and the other link kinds.
  - `SampleBox`: paste or upload ONE sample, **Find the fields** (`useDetectAttributes` with the open system, tool and environment),
    a table that proposes the level each field is saved on (product, platform, system...), **Save** or **Save and check again**
    (saves, then re-checks that system). It is open when the check found nothing, failed, or the system has no attributes;
    otherwise folded behind "Learn from a sample log instead" (kept mounted, so what was typed survives).
  - Removed: the three tabs, "Where do the fields come from?" and "Pull from product".
  - **Attributes assistant** (`AssistantPanel`, AI Assisted products): the first message is the pasted sample ("Read this line"), each
    turn POSTs `/attributes/assist` (`assistAttributes`, never cached) with the same sample and the answered `history`; the bot bubble lists
    what it understood and asks one question (answer chips or the input) or shows the proposal table (ticks, place, field, value,
    environment) with "Save N change(s) and check all systems" (`/attributes/changes`, then `onCheckAll`). `status: unavailable` shows the
    reason with "Find the fields without AI". "Find the fields without AI instead" / "Ask the attributes assistant instead" switch between it
    and `SampleBox`.
  - `SampleBox` also offers **Use the same fields for your other systems** (`othersFor`): a field whose value is the open system's name goes
    to the other systems on its platform with their own names (not databases, caches, brokers, storage); "Save for N systems and check again".
  - Tests: `pages/attributesAssistant.test.tsx`.
- Types `AttributeCheck*` in `api/types.ts`; the mock answers the check with canned statuses (`mock/install.ts`).
- Tests: `pages/attributesPage.test.tsx`, `integration/attributes.test.tsx`, `e2e/attributes.spec.ts`,
  `pages/pages.test.tsx` (`shouldShowAiAssistedFirstAsTheMvpDefault...`).

## Data export (PR-18)

- `pages/ExportPage.tsx` at `/export`, sidebar item "Data export" under Account (not in the bootstrap shell). Three screens kept in page
  state: choose (where your data is now, target PostgreSQL / MySQL and variants / Oracle, content data only / schema and data, a
  sticky summary bar with Preview, Copy, Download), preview (head, "…", tail, rows per table, size, checksum) and the loading guide
  (steps per target; psql without `-1`, `mysql`/`mariadb`, `sqlplus`; the UTC note on every variant).
- Hooks `useExportStatus` and `useExportPreview(target, content)` (keeps the previous preview while the next loads). Copy and download
  fetch `/export/script?target=&content=` on click through `api.text`/`api.blob` and `saveFile`; the file name comes from the preview.
- **The in-memory/trial-database warning lives on this page only** (`TrialWarning`, shown when `status.trialDatabase`): never on
  Investigate or any other screen (`shouldShowNoExportWarningOnTheInvestigatePage`, `e2e/export.spec.ts`).
- Tests: `pages/exportPage.test.tsx`, `e2e/export.spec.ts`. The mock records the status and a preview and script per target and
  content (`record-mock-data.mjs`, `recorded.json` `exports`) and serves them from `mock/install.ts`, so the page and its downloads
  work offline; the recorded database is in-memory H2, so the warning shows. Record from a fresh demo API, not one holding test data.

- **A broken stream says why** (`api/ask.ts` `streamFailureMessage`): the web server (nginx, `nginx.conf.template`, block for `/api/v1/products/{id}/ask`) closes an Ask stream that stays silent for **two minutes** (`SILENCE_LIMIT_MS`), for example while a clarifying question waits for the user. The same block turns **buffering off** (and the API sends `X-Accel-Buffering: no`): with buffering on, nginx held every event until the stream ended, so the clarifying question never reached the browser and the user only saw the error. The error is short: "Connection closed. Please start a new question." (after two minutes of silence, or while a question was waiting) or "The connection was lost. Please start a new question."; one banner (`ask-error`), and the example suggestions come back (they show in the `idle` and `error` phases).
- **Clarifying questions are a chat in the AI Assist box** (`AskPanel`): the user's question, Flowark's question as a bubble with its choices as buttons, the user's answers as bubbles (`state.history`), all inside the card (`.chat`, `.bubble.you` in the accent colour, `.bubble.bot` in `--accent-light`: the same cobalt tokens as the rest of the app, light and dark). While a question waits, the one input box at the bottom is the answer box (label "Your answer", button **Send**; disabled when the question does not allow typing); there is no second card or second Send. The bubble says to answer within 2 minutes.
- **Nothing named** (a vague question): the agent always asks the same first question, "What should I check? Pick one, or type a workflow, a system or an id", with the choices **A workflow**, **A system** and **An id (order, refund, correlation id)**; the next question lists the workflows or systems, or asks for the id (`graph._vague_clarification`).
- **Connectors drawer shows each tool's own access** (`components/settings/connectorGuides.ts`, `GUIDES` per vendor): only the reads the vendor's adapter supports are offered (Datadog has no service health, Splunk no traces or service health; a tool without an adapter keeps all six and no guide), each with "Needs: <scope>" (Dynatrace platform-token scopes, Datadog application-key scopes, Splunk capabilities), a "How to create the <vendor> credential" section with the steps in order, the agent-service settings that go with it (`FLOWARK_DT_*`, `FLOWARK_DD_*`, `FLOWARK_SPLUNK_*`) and a vendor example for the secret reference. A failed Test read that looks like a missing permission points to the Needs lines and the steps. Keep `GUIDES` in step with `docs/design/ai-agents.md` "Access each read needs".
- **Agent trail** (`components/ask/AgentTrailDrawer.tsx`): the `trace` event (`AgentTrace`, `TraceSpan` in `api/askTypes.ts`, kept as
  `AskState.trace`) shows an **Agent trail** link next to Manual search (title: time, tokens, cost); it opens a drawer from the right like the
  connector drawer: status, run id, time asked, totals, the reason when it did not answer, Copy JSON and Download, an **Errors only** filter
  (on by default when the run did not answer), and one row per step, children indented, each with time, tokens, status and a bar on the run's
  timeline. Every row opens to its details (model and cost, the judge rule for "Judged in code, no AI", the CLI command, exit code, rows, error,
  the prompt and reply or what it was given and returned). The footer adds up the tokens (orchestrator + subagents and tools) and names the
  slowest step. Tests `components/ask/agentTrail.test.tsx`.
- **Two Investigate links in the left navigation** (`components/InvestigateNav.tsx`, tests `investigateNav.test.tsx`): **AI Assist** (`/investigate`) and
  **Manual search** (`/investigate?mode=fields`), told apart by `?mode=fields`, are the entries under an "Investigate" heading. A product in AI Assisted
  mode sees both, a Links-Only product only Manual search; the mock builds keep the single "Investigate" link. The in-page "Manual search" and "AI Assist"
  links are gone (the Agent trail link stays in the AI Assist card); the page title follows the link ("AI Assist" or "Manual search"). The results below
  the question or the form are the same for both.

