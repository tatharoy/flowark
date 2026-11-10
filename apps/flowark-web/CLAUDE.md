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
- Pages: `Investigate`, `Setup` (6-step wizard), `Platforms`, `Systems`, `Workflows` (definitions + topology), `Settings`
  (Essential: Product, Environments, Teams with e-mail; Analysis and Advanced greyed as post-MVP). There is no Dashboard
  Links page: dashboards are embedded and edited on platforms, systems and workflows.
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

## Integration and end-to-end tests

- `src/integration/*.test.tsx`: the whole app (`App`) against a fake backend that answers from `src/mock/recorded.json` (real API
  answers). MSW (`src/test/server.ts`) intercepts the requests at the network layer, so the fetch client, query cache and routing
  run as in the browser; `sent` records what the page asked. Re-record after API or seed changes (see Mock build). Run with
  `npm run test:integration`.
- `e2e/*.spec.ts`: Playwright (Chromium) against the real API with the seeded demo (`npm run e2e`; needs Playwright 1.56 or newer on
  Node 24, older versions hang). Tests create their own data with unique names and clean up. Selectors use roles and exact label
  names (`getByRole('combobox', { name: 'Workflow', exact: true })`): `getByLabel` text includes the options of a wrapped select.
