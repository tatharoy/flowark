# Flowark

Flowark is a read-only investigation map for production systems. It holds what your organization knows about its
systems and workflows (which service calls which, where each one logs, which dashboards watch it). It turns an order
number, a payment id, a workflow or a system into the exact places to look in your own observability tools, for every
system involved, in the right environment.

It does this in two ways:

- **Manual search** builds deep links, already filtered by identifier, time window and environment, into Splunk,
  Datadog, Dynatrace, Elastic, Grafana, CloudWatch and custom tools. It never calls them.
- **AI Assist** (new in 1.0.0) answers a question in plain words, such as "what happened to order ORD-1234?". An
  agent reads your tools read-only and tells you, system by system, what was OK, what failed and why. Every row still
  carries the links, so you can check by hand.

Flowark never changes anything in the systems or tools it investigates, and it stores nothing about an investigation.

## The problem it solves

When something goes wrong, the slowest part is usually not fixing it but working out where to look:
- which services a request went through;
- which tool each one logs to;
- what the field names are;
- which index or environment to use.

That knowledge lives in a few people's heads and in bookmarks. Flowark writes it down once, as data, and gives
everyone the same five-minute path from "a customer says order X failed" to the log lines that show why.

## Who it helps

| Who | What changes |
|---|---|
| **On-call engineer (SRE)** | One identifier and one workflow give one row per system, each link already filtered. With AI Assist, the answer says where the request stopped. |
| **Production support (L2)** | An order reference alone is enough: Flowark searches every tool at once and shows which systems saw it, so the ticket goes to the right team with the evidence attached. |
| **Developer** | Health and dashboard links for every system of a workflow, in the test or production environment, without hunting for bookmarks. |
| **Architect** | Workflows, systems and platforms live as a reviewed, versioned description of the estate, with a topology view of every flow. |
| **Platform team** | One place to define environments, tools and shared platforms for all products. AI-generated onboarding fills it from the source code. |
| **New joiner** | Learns how the product fits together by following real workflows instead of asking around. |

## What it does

- **Investigate**
  - Manual search, in three modes: an identifier plus a workflow or system (one link per system), an identifier only
    (one search across every tool), or a workflow or system only (a health table).
  - AI Assist: questions in plain words, up to a few clarifying questions, a verdict, a status and confidence for each
    system, an incident summary to copy, and an agent trail that shows every step.
  - In 1.0.0, AI Assist reads Dynatrace (`dtctl`), Datadog (`pup`) and Splunk (`splunkctl`, experimental). Every other
    tool is links only.
- **Describe your estate**
  - An organization with its environments, tools and shared platforms.
  - Products with their platforms, systems and workflows (entry points, protocols and connections), attributes and
    dashboards.
- **Set it up quickly**
  - A setup wizard.
  - **Discover with AI**: GitHub Copilot prompts and Claude skills that read your repositories and write the systems
    and workflows as JSON.
  - JSON upload with validate, dry run and apply, and one JSON document per product (`/configuration`).
- **Run it your way**
  - From source, with Docker Compose, or on Kubernetes with the Helm chart (AKS, EKS, minikube).
  - On H2, SQLite, PostgreSQL, MySQL/MariaDB or Oracle.
  - A data export moves a trial database to a production one.
- **Integrate**
  - A documented REST API (Swagger UI at `/swagger-ui.html`).
  - Drop-in YAML dialects for new tool vendors.

## Quick start (Docker, about 5 minutes)

You need Docker. From the repository root:

```bash
docker compose --profile sqlite up -d --build
```

Open <http://localhost:5173>. Flowark starts with two demo products, so you can try Manual search straight away. The
data is kept in a Docker volume. Stop it with `docker compose --profile sqlite down`, which keeps the data.

**To try AI Assist** you also need an Anthropic API key and a read-only credential for Dynatrace, Datadog or Splunk:

1. Copy `docker-compose.agent.env.example` to `.env` and fill in the key and the credentials. They stay in that file
   and in the agent container, never in Flowark's database.
2. Run the compose command again.
3. Set it up in Flowark, in this order:
   1. **Setup → Mode**: choose **AI Assisted**.
   2. **Settings → AI Model**: turn AI on for the environment.
   3. **Settings → Connectors**: give each tool its secret reference, then press **Test read**.

Without a key, AI Assist falls back to the links and says so. The full guide is the documentation chapter "Set up AI
Assist".

## Ways to run Flowark

| Where | How | Guide |
|---|---|---|
| **From source** | API: `./gradlew :apps:flowark-api-service:bootRun` (JDK 21, port 8080, in-memory H2 with demo data). Web: `cd apps/flowark-web && npm install && npm run dev` (Node 20+, port 5173). Agent, optional: `cd apps/flowark-agent && uv sync && uv run uvicorn flowark_agent.app:create_app --factory --port 8090` (Python 3.12). | Run locally; Use an IDE |
| **Docker Compose** | `docker compose --profile sqlite up -d --build` (SQLite, demo data) or `--profile postgres` (PostgreSQL, no demo data). Never run both profiles at once. `docker-compose.persistent.yml` is a PostgreSQL stack seeded with the demo data once, for shared development. | Docker |
| **Kubernetes** | `helm install flowark deploy/helm/flowark -f deploy/helm/flowark/values-<minikube\|aks\|eks>.yaml`: API, web, an optional agent and an ingress, with managed PostgreSQL and the cloud's secret store on AKS and EKS. | Kubernetes; `deploy/helm/flowark/README.md` |
| **Production database** | PostgreSQL, MySQL 8 or MariaDB 10.6+, or Oracle 19c+ (profiles `postgres`, `mysql`, `oracle`). The database must be empty at first start, and Flowark runs in UTC. To move a trial, use Data export. | Configuration; Data export |

Settings you will want to change before any shared use:

| Setting | Variable |
|---|---|
| Demo data off | `FLOWARK_SEED_ENABLED=false` |
| Key that encrypts stored secrets and signs agent run tokens | `FLOWARK_SECURITY_SECRET` |
| The browser address of the web app (CORS) | `FLOWARK_CORS_ALLOWED_ORIGINS` |
| Where AI Assist's agent runs (blank means links only) | `FLOWARK_AGENT_URL` |

## Setting up your company

1. **Organization.** Create it, then add its **environments** (for example Production and Test) and its **tools**
   (vendor, purpose and address per environment). Add any **shared platforms** (a Kubernetes cluster, a database
   server, a message broker).
2. **Product.** Create a product, then follow **Setup**:
   1. load a JSON definition, or start empty;
   2. name the product;
   3. choose the mode (Links-Only or AI Assisted);
   4. pick the tools it uses.
3. **Platforms, systems and workflows.** Add them by hand, upload JSON, or generate them with **Discover with AI**.
   Run the systems prompt first, then the workflows prompt, on your repositories.
4. **Attributes & Tools.** Map each tool's field names, such as the correlation id or the service tag, using a sample
   log line.
5. **Investigate.** Try Manual search with a real identifier. Turn on AI Assist when the links are right.

The documentation walks through each step with screenshots: Before you start, Organization, Setup wizard, Platforms,
Systems, Workflows, JSON definitions, Discover with AI and Your first investigation.

## Documentation

The full documentation is a static site. Build it with:

```bash
python docs/site-src/build.py
```

Then open `docs/site/index.html`. The site is the single source of truth. Its chapter sources are in
`docs/site-src/chapters/`, and "Maintaining the docs" explains how it is built, how its screenshots are taken and how
its commands are verified.

## Repository map

| Path | What it is |
|---|---|
| `apps/flowark-model` | Java 21 contracts library: DTOs, enums, the product definition and agent JSON schemas. No logic. |
| `apps/flowark-api-service` | Spring Boot 3.5 API, the front door. Owns the database, settings, links and the AI Assist relay. |
| `apps/flowark-linking` | Plain Java linking engine that builds the deep links. |
| `apps/flowark-dialects` | YAML vendor dialects (Splunk, Datadog, Dynatrace, Elastic, Grafana, CloudWatch...), with golden examples. |
| `apps/flowark-agent` | Python 3.12 agent service for AI Assist (FastAPI, LangGraph). Read-only vendor adapters over `dtctl`, `pup` and `splunkctl`. |
| `apps/flowark-web` | React 18 and Vite web app, also used for the clickable mocks. |
| `onboarding/` | The Discover with AI prompts (Copilot) and skills (Claude), with their rules and examples. |
| `dialects/` | Your own extra dialects, loaded through `FLOWARK_DIALECTS_DIR`. |
| `deploy/helm/flowark` | The Helm chart. |
| `docs/` | The documentation site source, the PRD, the decision log, designs, JSON schemas and wireframes. |
| `scripts/` | Checks that need Docker, such as the data export verification. |
| `.run/`, `.vscode/` | Shared IntelliJ and VS Code run configurations. |

## Status and principles

- **Read-only.** Flowark never writes to the systems or tools it investigates. AI Assist reads only, with read-only
  credentials that you create, through an allowlist of read commands.
- **Nothing stored about investigations.** Questions, answers and the agent trail are not kept. AI steps go to the
  application logs only, at the level you configure.
- **Secrets by reference only.** Connectors hold a reference such as `env:NAME` or `file:/path`, never the token
  itself.
- **No sign-in yet.** Put Flowark behind your company's SSO, an ingress with authentication, or a VPN.
- **Not built yet:** sign-in and roles, Flow Pulse (scheduled health of each product), the MCP transport for AI
  Assist, secret stores such as Vault or a cloud key vault, and AI Assist for more vendors.

## Contributing

`./gradlew check` runs every Java test, coverage, Checkstyle and SpotBugs, and must pass with no warnings. The web app
uses `npm test` and `npm run build` in `apps/flowark-web`. The agent uses `uv run pytest`, `ruff` and `mypy` in
`apps/flowark-agent`. Each app has a `CLAUDE.md` with its rules, test scenarios and gotchas. `docs/decisions.md`
records every design decision, and it wins over the older design documents.
