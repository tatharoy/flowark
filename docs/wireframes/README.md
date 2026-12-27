# Wireframes and mocks

These are design artefacts. The built product is documented in the documentation site (`docs/site-src`). Where a mock
and the app differ, the app is right.

| File | What it is | How it is made |
|---|---|---|
| `flowark-app-mock.html` | **The app mock**: the real web app on recorded demo data, every screen clickable, no backend needed. It also shows the screens designed next (prompt library, Dynatrace MCP). | `cd apps/flowark-web && npm run build:mock` |
| `flowark-attributes-v4.html` | The Attributes & Tools design page on its own (built). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-attributes-api.html` | The Attributes & Tools API, shown like Swagger UI, with request and response examples (built). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-investigate-results.html` | The Investigate results design: Logs · Health · Trace. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-linking-classes.html` | The linking engine's class diagrams (built in `apps/flowark-linking`). | hand-written |
| `flowark-organization-platforms.html`, `flowark-organization-setup.html` | The organization platforms, Setup and workflow JSON design (built). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-export-database.html` | The **Data export** design (PR-18): the export page, the script preview, the loading steps and the page after loading (built). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-saved-prompts.html` | **Saved prompts and the Dynatrace MCP connection**: every screen, for review. Design in `docs/design/saved-prompts-and-dynatrace-mcp.md`. Not built. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-app-mock-post-mvp-ui.html` | **The post-MVP app mock**: the app mock plus the next-level screens on demo data. A role picker in the ribbon shows the permission states. | `cd apps/flowark-web && npm run build:mock-post` |
| `flowark-post-index.html` | **The post-MVP design**: an index of the pages below, with open questions. Notes are in `docs/design/post-mvp-ui.md`, decisions in `docs/post-mvp-decisions.md`. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-post-investigate.html` | Investigate in plain words: status, error and cause per system, links kept. Built in 1.0.0 as **AI Assist**. | same |
| `flowark-post-pulse.html` | Flow Pulse: messages flowing per workflow, what the dashboards say, coverage suggestions. Not built. | same |
| `flowark-post-settings.html` | Settings with Flow Pulse, Connectors, PII masking, AI model and Deployment. Connectors and AI Model are built; the rest is not. | same |
| `flowark-post-enterprise.html` | Sign-in and its screens, groups to roles, restricted systems, audit log. Not built. | same |

The design pages are built from the web app's own stylesheet and icon set, and the app mock is the app itself, so
everything here looks and behaves like the application. Sources of the design pages are in `src/`.
