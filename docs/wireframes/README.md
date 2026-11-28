# Wireframes and mocks

| File | What it is | How it is made |
|---|---|---|
| `flowark-app-mock.html` | **The app mock**: the real web app on recorded demo data, every screen clickable, no backend needed. Designed but not yet built screens (Attributes & Tools, Investigate results as Logs · Health · Trace) are included and marked **Design**. | `cd apps/flowark-web && npm run build:mock` |
| `flowark-attributes-v4.html` | The Attributes & Tools design page on its own (also shown inside the app mock). | `python docs/wireframes/src/build-mocks.py` |
| `flowark-attributes-api.html` | The Attributes & Tools API, shown like Swagger UI, with request and response examples. | `python docs/wireframes/src/build-mocks.py` |
| `flowark-export-database.html` | **Data export** design (PR-18): the export page, the script preview, loading steps and the page after loading. Design only, not built yet. | `python docs/wireframes/src/build-mocks.py` |

The design pages are built from the web app's own stylesheet and icon set, and the app mock is the app itself, so
everything here looks and behaves like the application. Sources of the design pages are in `src/`.
