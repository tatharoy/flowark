# Wireframes and mocks

| File | What it is | How it is made |
|---|---|---|
| `flowark-app-mock.html` | **The app mock**: the real web app on recorded demo data, every screen clickable, no backend needed. Designed but not yet built screens (Attributes & Tools, Investigate results as Logs · Health · Trace) are included and marked **Design**. | `cd apps/flowark-web && npm run build:mock` |
| `flowark-attributes-v4.html` | The Attributes & Tools design page on its own (also shown inside the app mock). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-attributes-api.html` | The Attributes & Tools API, shown like Swagger UI, with request and response examples. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-app-mock-post-mvp-ui.html` | **Post-MVP app mock**: the app mock plus the next-level screens (ask in plain words, Flow Pulse, new Settings sections, sign-in and roles, audit log) on demo data; a role picker in the ribbon shows permission states. No backend exists for them yet. | `cd apps/flowark-web && npm run build:mock-post` |
| `flowark-post-index.html` | **Post-MVP design** (not built): index of the pages below, with open questions. Notes in `docs/design/post-mvp-ui.md`, decisions in `docs/post-mvp-decisions.md`. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-post-investigate.html` | Investigate in plain words: status, error and cause per system, links kept. | same |
| `flowark-post-pulse.html` | Flow Pulse: messages flowing per workflow, what the dashboards say, coverage suggestions. | same |
| `flowark-post-settings.html` | Settings with Flow Pulse, Connectors, PII masking, AI model, Deployment. | same |
| `flowark-post-enterprise.html` | Sign-in and its screens, groups to roles, restricted systems, audit log. | same |
| `flowark-export-database.html` | **Data export** design (PR-18): the export page, the script preview, loading steps and the page after loading. Design only, not built yet. | `python docs/wireframes/src/build-mocks.py` |

The design pages are built from the web app's own stylesheet and icon set, and the app mock is the app itself, so
everything here looks and behaves like the application. Sources of the design pages are in `src/`.
