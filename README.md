# Flowark

Flowark is a monorepo for frontend, backend, and model services.

## Repository structure

```text
flowark/
├─ README.md
├─ .gitignore
├─ .dockerignore
├─ docker-compose.yml
├─ apps/
│  ├─ flowark-web/
│  ├─ flowark-api-service/
│  └─ flowark-model/
├─ infra/
├─ scripts/
├─ docs/
└─ .github/
```

## Apps

- `apps/flowark-web` - React frontend application
- `apps/flowark-api-service` - Spring Boot API service
- `apps/flowark-model` - Java 21 model library (not runnable; builds a model JAR only)

This repository is intentionally structured so each application can be built, tested, and deployed independently while still being managed from a single monorepo.

## Documentation

The product documentation is a static site in `docs/site`: open `docs/site/index.html` in a browser, or publish the
folder (GitHub Pages works). It covers what Flowark is, personas, architecture, step-by-step setup with screenshots,
Discover with AI, adding tool vendors, running locally, in the IDE, with Docker and on Kubernetes. Its source is
`docs/site-src`; see "Maintaining these docs" in the site.

## Installation

Flowark is two processes: the API (Spring Boot, default port 8080) and the web app (static files built with Vite).
It only builds links into your monitoring tools and never calls them, so it needs no access to your logs, only a
configuration database and network reach from users' browsers.

Requirements: JDK 21 (Temurin) for the API, Node 20+ to build the web app. The Gradle wrapper is in the repository.

### Quick start (any machine)

```bash
./gradlew :apps:flowark-api-service:bootRun                       # API on http://localhost:8080 (demo data)
cd apps/flowark-web && npm install && npm run dev                 # web app on http://localhost:5173
```

The API CORS allow-list defaults to `http://localhost:5173`; set `flowark.cors.allowed-origins` (or
`FLOWARK_CORS_ALLOWED_ORIGINS`) to the address users open when you serve the web app elsewhere.

### Where Flowark runs

Pick the option that fits your platform team. The configuration (products, tools, systems, workflows) is stored in the
database, so choose a database that survives restarts.

| Where | How |
|---|---|
| **Local laptop** | The quick start above. Default profile is an in-memory H2 database with demo data; use `--spring.profiles.active=h2-file` or `sqlite` to keep data between runs. |
| **Docker** | `docker compose --profile sqlite up --build` builds both images and serves Flowark on `http://localhost:5173` (SQLite in the `flowark-data` volume, demo data on; `FLOWARK_SEED_ENABLED=false` for real use). `docker compose --profile postgres up --build` instead runs a persisted PostgreSQL database (no demo data). `docker compose -f docker-compose.persistent.yml up --build` runs the same PostgreSQL setup but with the demo data seeded once and kept across restarts, for ongoing local or shared development. The images are `apps/flowark-api-service/Dockerfile` (build context: the repository root) and `apps/flowark-web/Dockerfile` (nginx, proxies `/api`); every base image is overridable for an organization's own vulnerability-patched mirrors (see "Base images" in `CLAUDE.md`). |
| **Virtual machine** | Run the jar as a service (systemd or Windows service) behind nginx or IIS: serve `dist/` and proxy `/api` to `localhost:8080`. Put the SQLite file on a backed-up disk. |
| **Kubernetes (EKS / AKS / GKE)** | One Deployment for the API (one replica with SQLite on a persistent volume, or several once an external database is available) and one for the static web files, behind an ingress that routes `/api` to the API. Pass settings as environment variables or a ConfigMap. |

### Settings you will want to change

| Setting | Variable | Notes |
|---|---|---|
| Demo data | `FLOWARK_SEED_ENABLED=false` | Turn off for real use; the two demo products are only for trying Flowark. |
| Secret encryption key | `FLOWARK_SECURITY_SECRET` | Encrypts stored secrets. Change it from the default before any shared use. |
| SQLite file | `FLOWARK_SQLITE_PATH` | With `SPRING_PROFILES_ACTIVE=sqlite`. |
| Web origin | `flowark.cors.allowed-origins` | The browser address of the web app. |
| API address for `npm run dev` | `FLOWARK_API_URL` | Where the Vite dev server proxies `/api`. |

After the first start open the web app and follow **Setup**: load a product definition JSON (or start from scratch),
name the product, connect your tools, then add platforms, systems and workflows.
