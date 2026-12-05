# Flowark — Product Requirements Document

Oct 27, 2026 · @tathagata roy

Flowark is an open-source distributed data-flow investigation platform that helps support teams trace where data went across complex distributed architectures — and find where it stopped.

## Product Vision and Identity

**Product Name:** Flowark

**Tagline:** Trace your data. Find the failure. Fix the flow.

**What it is:** Flowark is a distributed data-flow investigation platform. It gives support and engineering teams a single place to trace where a request, message, or transaction went across a complex architecture — and pinpoint where it stopped, failed, or never arrived.

**The problem it solves:** In distributed systems — microservices, event-driven architectures, multi-cloud environments — a single business transaction can touch dozens of systems: load balancers, APIs, databases, message brokers, serverless functions, integration platforms, and more. When something goes wrong, L1 through L3 support teams spend hours jumping between tools, guessing which system to check next, and manually correlating logs across platforms. There is no unified view of where the data actually went.

**Who it serves:** Operations and support teams (L1, L2, L3), site reliability engineers, DevOps engineers, platform teams, and any team responsible for investigating data-flow issues across distributed systems.

**Product type:** Open-source software, released under the AGPL-3.0 license. Created and maintained by Tathagata Roy. Community contributions are welcome under a Contributor License Agreement (CLA) that preserves the creator's ability to offer commercial licensing in the future.

**Deployment flexibility:** Flowark can run locally on a developer's machine, as a containerized service, or deployed to any Kubernetes environment (AKS, EKS, GKE) or virtual machine. It is equally at home in a public cloud and in a private on-premise data center.

**Key differentiator:** Flowark is a read-only investigation tool. It never writes to, modifies, or interferes with the systems it investigates. It works by connecting to your existing monitoring and logging tools — Splunk, Datadog, Dynatrace, the ELK stack, and others — and giving you a unified view of the data flow without requiring you to move your logs or change your infrastructure.

## Core Product Principles

Every feature, design decision, and roadmap priority in Flowark is governed by these five principles.

**1. Accuracy Before Speed.** A wrong answer is worse than a slow one. Flowark will never guess where data went. Every result is backed by evidence from the source systems, and every piece of evidence carries a confidence level: Confirmed (found in the source), Inferred (derived from related evidence), or Unknown (no evidence found). When Flowark cannot confirm something, it says so clearly.

**2. Deterministic First, AI Second.** Before any AI model is involved, Flowark uses rule-based, deterministic logic to investigate data flows. Deep links into tools, structured queries against log platforms, and pattern-matched correlation IDs are the foundation. AI layers are added on top — never as a replacement — and only when the user opts in.

**3. AI Is Optional.** Flowark delivers full value without any AI model connected. The MVP ships with zero AI dependency. AI-assisted investigation is a future enhancement that teams can adopt when they are ready, with full control over what data, if any, is shared with an AI model.

**4. Read-Only Product.** Flowark never writes to, modifies, or interferes with the systems it investigates. It reads logs, queries tools, and follows deep links. It is a pure investigation tool. This makes it safe to deploy in any environment, including production, without risk of side effects.

**5. Raw Logs Stay in Source Systems.** Flowark does not ingest, copy, or store raw log data. Logs remain in the monitoring and logging platforms where they already live (Splunk, Datadog, ELK, etc.). Flowark stores only configuration, workflow definitions, and investigation metadata. This eliminates data-residency concerns and keeps storage costs at zero.

## MVP Features (v0.1)

The MVP operates in Links-Only mode: given any combination of an identifier (correlation ID, order number, transaction ID), a workflow, or a system — along with a mandatory environment — Flowark generates deep links directly into your existing tools. No data is queried, no AI is used, and no log access is required.

**1. Investigation (Links-Only Mode)** *(Updated: for every system the results group links by kind: log search links from log tools, service health and trace links from APM and tracing tools, all for the chosen time range, with static dashboards listed below; see PR-17.)* The user provides at least one of: an identifier, a workflow, or a system — in any combination — along with a mandatory environment and a time range, then clicks Investigate. Flowark returns a table of deep links — one per system in the selected scope — that open directly in the team's tools (Splunk, Datadog, Dynatrace, etc.) at the right time range and with the right search terms pre-filled. Each tool link is accompanied by a Login action that opens the tool's base URL in a new tab, allowing the user to authenticate before clicking the deep link. Three result modes are supported: Mode A (identifier + workflow and/or system selected) returns a per-system links table; Mode B (identifier only, no workflow or system selected) returns a single aggregated search link across all configured tools; Mode C (workflow and/or system only, no identifier) returns a workflow health table showing the status of each system without a specific transaction. When a workflow is selected, any dashboard links tagged to that workflow also appear in the results.

**2. Systems Inventory** A registry of every application and system in the organization. Each system entry records its name, type (microservice, database, message broker, Lambda, API gateway, etc.), the environments it runs in, and which tool covers it. Systems can be added individually through a form, or bulk-imported from Excel, CSV, or JSON files. The inventory is the foundation that workflows are built on.

**3. Workflow Definitions** A workflow represents one specific API path through a distributed system — for example, *POST /payments* (Create Payment) or *GET /payments/{id}* (Payment History). Each workflow has an entry point (system + HTTP method + endpoint) that starts the flow, a sequence of systems the request passes through, and enriched connections between them. Each connection captures request fields (identifier field, other fields), response expectations (success codes, error codes, response fields), and an optional correlation mapping that shows how identifiers translate between systems (e.g., orderId in the upstream system becomes payment\_ref in the downstream system). Workflows can be favorited for quick access and organized with tags for filtering. They can be created manually using a form-based editor, imported from a JSON array, or extracted using an enterprise AI tool with a provided prompt template that returns multiple workflow objects.

**4. Dashboard Links** *(Updated: static dashboards are now embedded on systems, platforms, workflows and the product instead of a separate registry; vendor health pages are platform dashboards.)* A registry of links to existing APM dashboards, Grafana boards, status pages, and vendor health URLs. Teams register the dashboards they already use, organized by system and environment, with an optional workflow tag so that tagged dashboards appear automatically in investigation results for that workflow. Anyone investigating an issue can jump to the relevant dashboard in one click. Links can be added individually or bulk-imported from YAML, JSON, Excel, Google Sheets, or CSV.

**5. Setup Wizard** A guided six-step onboarding flow: optionally load the whole product from a JSON definition (with a readable and a raw view of its schema), name the product (with environments and teams), choose the investigation mode, connect tools (what each is for, a default address and environment addresses), teach Flowark the log fields (attributes), and review a summary with readiness checks. The wizard produces a working configuration that lets the user start investigating immediately.

**6. Settings** A three-tier settings interface organized by complexity: Essential (product, environments, teams with a contact e-mail), Analysis (connector configuration, PII masking rules), and Advanced (AI model selection, API keys, deployment options). In the MVP only Essential is active; Analysis and Advanced are shown greyed as post-MVP. Tools are configured in Setup.

**7. Attributes & Tools** *(designed, PR-17)* The fields each tool needs to find a system's logs, services and traces, stored on the tool, environment, platform, product, system or workflow they belong to; learned from pasted log samples; with the final link for every tool shown per system.

**8. Data Export** *(designed, PR-18)* Export everything in Flowark's database as a SQL script for PostgreSQL, MySQL (and variants) or Oracle, to move it once from the in-memory database (or a demo container) into a production database. Flowark warns when it runs on a database that is not persistent.

## Post-MVP Planned Features

The following features are planned for future releases. Nothing below is part of the MVP. They are organized by development phase.

**Phase 2 — Connectors and Deterministic Investigation (v0.2)**

- **Deterministic Investigation Mode.** Flowark queries tools directly using structured queries, retrieves evidence, and displays results with confidence levels (Confirmed, Inferred, Unknown) — all without AI.
- **Connector Plugin System.** A composable, capability-driven plugin architecture that lets Flowark connect to any tool, log platform, message broker, or data store. Connectors are built from five layers: Transport, Authentication, Query Adapter, Evidence Mapper, and Deep Link Builder.
- **Connector SDK.** A development kit for the community to build and contribute connectors for new systems.
- **Visual Topology Builder.** A drag-and-drop canvas for building and viewing workflow topologies, with interactive node layout and connection drawing.
- **Trace Visualization.** Color-coded system nodes showing status (success, failure, timeout, unknown) with a timeline bar showing the sequence and duration of each hop.
- **Plain-English to Native Query Translation.** Flowark translates a single search intent into the native query language of each tool (SPL for Splunk, DQL for Dynatrace, KQL for ELK, etc.).
- **Cross-Workflow Search.** Search for an identifier across all defined workflows simultaneously.
- **ID Chain (Cross-System Identifier Mapping).** Map how identifiers change as they move between systems (e.g., an order ID becomes a payment reference becomes a fulfillment ticket number).
- **Smart Investigation Planning.** An intelligent query sequencing engine that decides which systems to check first based on workflow topology, historical failure patterns, and the type of identifier provided.
- **SSE Streaming.** Real-time streaming of investigation results as they arrive from each connector, so the user sees progress without waiting for all systems to respond.

**Phase 3 — AI Layer (v0.3)**

- **AI-Assisted Investigation Mode.** An optional mode where an AI model analyzes the collected evidence and suggests what the problem is, what caused it, and what to check next.
- **Multi-Agent AI Coordination.** A system of specialized AI agents — Log Analyst, Pattern Matcher, Root Cause Reasoner, and Knowledge Base Agent — coordinated by an Orchestrator that delegates tasks based on the type of investigation.
- **Model-Agnostic AI Gateway.** Connect to any AI provider: Claude, OpenAI, Azure OpenAI, Google Vertex AI, or local models. The gateway normalizes requests and responses so the AI layer works identically regardless of provider.
- **PII Data Masking.** Automatic detection and masking of personally identifiable information before any data is sent to an AI model. Applies only to the AI pathway; raw investigation results remain unmasked for the user. Masking covers names, emails, phone numbers, addresses, financial data, health information, and custom patterns defined by the team.
- **AI Reasoning Rules.** A set of rules that govern how the AI analyzes evidence: always check the first system in the chain first, never assume success without evidence, distinguish between "no data found" and "system confirmed no record," and others.
- **Prompt and Skill Library.** Pre-built AI prompts optimized for common failure modes: timeout chains, partial completions, message queue backlogs, database deadlocks, authentication failures, and more.
- **Prompt Injection Protection.** Safeguards preventing log content from being interpreted as AI instructions.
- **Natural Language Query.** Users can describe an issue in plain language (e.g., "object id abc is not working in workflow xyz, find me where there can be an issue") and the AI layer interprets the query, maps it to the relevant workflow and systems, and runs the investigation automatically — returning the same deep links, evidence, and suggestions as a manual investigation.

**Phase 4 — Production Ready (v1.0)**

- **Dashboard (Real-Time Monitoring).** A live dashboard showing active investigations, system health, and recent failure patterns across all workflows.
- **Flow Pulse (Health Check Monitoring).** Periodic automated health checks that run against defined workflows and surface issues before users report them.
- **Reference Architecture Library.** Pre-built templates for ten common distributed architecture patterns (e-commerce, payment processing, event-driven microservices, etc.), each with a debugging playbook.
- **Auditing.** A complete audit trail of every investigation, configuration change, and system access, with tamper-evident logging.
- **Secret Management.** Pluggable secret providers (HashiCorp Vault, AWS Secrets Manager, Azure Key Vault, environment variables) for storing connector credentials securely.
- **Health Check Mode.** Lightweight connectivity tests that verify Flowark can reach each configured tool without running a full investigation.

**Future Roadmap (Beyond v1.0)**

- **ServiceNow MCP Integration.** Connect to past incident reports and knowledge base articles to suggest what may be wrong based on historical patterns.
- **AI Code Scanner.** Analyze application source code to automatically discover system connections and build workflow definitions.
- **Coverage Analysis.** Identify gaps in monitoring — systems in a workflow that have no connector configured or no log schema defined.
- **Vector Database (pgvector).** Store investigation patterns, architecture templates, and historical findings for similarity-based retrieval by the AI layer.
- **Alerting and Monitoring.** Proactive alerts when Flow Pulse detects a degradation or failure in a monitored workflow.
- **Multi-Tenant and RBAC.** Role-based access control and multi-tenancy for large organizations with multiple teams.
- **Architecture Reconciliation.** Compare defined workflows against actual runtime behavior to detect drift.
- **Playwright Screen Reader Connector.** A connector that uses browser automation to extract data from tools that have no API.

## Wireframes

The current reference is the running web app (`apps/flowark-web`) and its one-file mock `docs/wireframes/flowark-app-mock.html` (the app on recorded demo data, including the designed Attributes & Tools and Investigate screens marked Design), plus the Attributes & Tools API mock in `docs/wireframes/`. The original MVP wireframes were an interactive HTML prototype (v7). The prototype covers every screen in the MVP: Investigate, Results (all three modes), Dashboard Links, Systems Inventory, Import Systems, Workflows, Workflow Editor, Setup Wizard (all five steps), and Settings.

Post-MVP screens (Dashboard and Flow Pulse) appear in the navigation as disabled placeholders, clearly labeled "Post-MVP."

The wireframes are the authoritative reference for the MVP user experience. Every product requirement in the next section maps to a screen or flow in the prototype.

**Navigation structure (from wireframes):**

- **Investigate section:** Investigate, Results
- **Monitor section:** Dashboard (disabled — Post-MVP), Flow Pulse (disabled — Post-MVP). Dashboard Links is no longer a screen (dashboards are embedded).
- **Configure section:** Setup, Platforms, Systems, Workflows, Attributes & Tools (designed), Settings

The wireframe file is attached to this project as `flowark-mvp-wireframes.html`.

## Product Requirements

> **Update (product definition model).** Systems now belong to **platforms** and carry a coarse `type` plus free-form
> `metadata`; environments of a system come from its platform; search links are filtered by typed **attributes**
> (per tool type or tool, environment and region); static dashboards are embedded on systems, platforms, workflows and
> the product; and a whole product can be exported, checked and applied as one JSON document. This changes PR-04 to
> PR-07, PR-13, PR-14 and PR-15. See `decisions.md` ("Product definition model") for the rules.
>
> **Update (v0.3 web app, v0.4 design).** Investigation results group links per system by kind (logs, service health,
> traces) from every configured tool, with static dashboards below (PR-01 to PR-03). The Setup wizard has six steps
> (PR-15). Settings keep only the Essential tier active (PR-16). Attributes & Tools is specified in PR-17. Details in
> `decisions.md` and `docs/design/`.


Each requirement is a business-level specification of a capability Flowark must deliver in the MVP. Requirements are numbered PR-01 through PR-18.

---

### PR-01: Investigation with Identifier and Workflow (Mode A)

**Description:** A user can investigate a specific transaction by providing an identifier and optionally selecting a workflow and/or a system. Flowark returns a table of deep links, one per system in the selected scope, each pre-filled with the identifier, time range, and environment. Each tool link includes a Login action that opens the tool’s base URL in a new tab so the user can authenticate before clicking the deep link.

**Input:** Identifier (free text, e.g., correlation ID, order number), workflow selection (optional), system selection (optional), environment selection (mandatory), time range (start and end). At least one of identifier, workflow, or system must be provided.

**Output:** A results table with one row per system in the selected scope. Each row shows the system name, system type, and a clickable deep link that opens the relevant tool with the search pre-filled. Each link is accompanied by a Login button that opens the tool’s base URL for authentication. If a workflow is selected and has tagged dashboard links, those appear in a separate Dashboard Links section below the main results.

**Flow:** User navigates to Investigate → pastes identifier → optionally selects workflow and/or system from dropdowns → selects environment → sets time range → clicks Investigate → results table appears with deep links per system, each with a Login action.

**Success Criteria:** Every system in the selected workflow produces a valid deep link. Clicking any link opens the correct tool at the correct time range with the identifier pre-filled in the search. Results appear within 2 seconds.

**Failure Criteria:** A system in the workflow has no connector configured (link cannot be generated). The deep link opens the tool but with incorrect search parameters. The results table is empty when the workflow has systems defined.

---

### PR-02: Investigation with Identifier Only (Mode B)

**Description:** A user can investigate a transaction without selecting a specific workflow or system. Flowark returns a single aggregated search link that searches for the identifier across all configured tools.

**Input:** Identifier (free text), environment selection (mandatory). No workflow or system selected.

**Output:** A single deep link that opens a search across all configured tools for the given identifier. A Login button accompanies the link for tool authentication.

**Flow:** User navigates to Investigate → pastes identifier → leaves workflow unselected → selects environment → sets time range → clicks Investigate → a single aggregated search link is returned.

**Success Criteria:** The aggregated link opens a valid search in the team's primary tool. The search covers the correct time range and identifier.

**Failure Criteria:** No tools are configured, so no link can be generated. The link opens an invalid or expired search.

---

### PR-03: Investigation with Workflow Only (Mode C)

**Description:** A user can view the health status of an entire workflow or a specific system without a transaction identifier. Flowark returns a table showing each system in the selected scope with its dashboard link, Login action, and general status information. Dashboard links tagged to the selected workflow also appear in the results.

**Input:** Workflow selection, environment selection. No identifier provided.

**Output:** A workflow health table with one row per system, showing the system name, type, environment, and a link to its monitoring dashboard.

**Flow:** User navigates to Investigate → selects workflow → selects environment → leaves identifier empty → clicks Investigate → workflow health table appears.

**Success Criteria:** Every system in the workflow appears in the table. Dashboard links open the correct monitoring view for each system. The table clearly indicates systems that have no dashboard link configured.

**Failure Criteria:** The table shows systems that are not part of the selected workflow. Dashboard links point to wrong environments.

---

### PR-04: Systems Inventory — Manual Entry

**Description:** A user can register a system in the inventory by filling out a form with the system's details.

**Input:** System name, system type (selected from a predefined list: microservice, database, message broker, Lambda, API gateway, load balancer, integration platform, etc.), environments the system runs in, the tool that covers it, and optional metadata (team owner, description), plus an optional log index and an optional identifier field (the log field that holds the identifier in this system's logs; when left empty Flowark searches `correlationId` and all indexes). The identifier field and log index belong to the system, not to the tool, because each system can name them differently.

**Output:** The system is saved to the inventory and appears in the systems list. It becomes available for selection when building workflows.

**Flow:** User navigates to Systems → clicks Add System → fills out the form → clicks Save → system appears in the list.

**Success Criteria:** The system is saved with all fields. It appears in search results and in the workflow editor's system picker. Duplicate system names within the same environment are prevented.

**Failure Criteria:** Required fields are missing and the form submits anyway. The system is saved but does not appear in the workflow editor.

---

### PR-05: Systems Inventory — Bulk Import

**Description:** A user can import multiple systems at once from a structured file.

**Input:** An Excel (.xlsx), CSV, or JSON file containing system definitions. Each row or object represents one system with the same fields as the manual entry form.

**Output:** A validation summary showing how many systems were successfully imported, how many had errors (with details), and how many were skipped as duplicates.

**Flow:** User navigates to Systems → clicks Import → uploads file → Flowark validates the data → displays validation summary → user confirms import → systems are added to inventory.

**Success Criteria:** Valid systems are imported correctly. Invalid rows are reported with clear error messages (missing required fields, invalid system type, etc.). The user can fix errors and re-import. Duplicates are identified and the user chooses whether to skip or update them.

**Failure Criteria:** The import silently skips invalid rows without reporting errors. The import creates duplicate entries. The import corrupts existing system data.

---

### PR-06: Systems Inventory — Search and Filter

**Description:** A user can search and filter the systems inventory to find specific systems.

**Input:** Search text (matches against system name), filter by system type, filter by environment.

**Output:** A filtered list of systems matching the search and filter criteria.

**Flow:** User navigates to Systems → types in the search bar and/or selects filters → the list updates in real time to show matching systems.

**Success Criteria:** Search is case-insensitive and matches partial names. Filters can be combined (e.g., type = "database" AND environment = "production"). Results update as the user types. Clearing all filters restores the full list.

**Failure Criteria:** Search returns no results for a system that exists. Filters conflict with each other and produce an empty list when results should exist.

---

### PR-07: Systems Inventory — Edit and Delete

**Description:** A user can edit the details of an existing system in the inventory, or delete a system that is no longer needed. A system that is currently part of any workflow cannot be deleted until it is removed from all workflows.

**Input (Edit):** Updated values for any system field: name, type, environments, tool, team owner, description.

**Input (Delete):** Confirmation that the user wants to delete the selected system.

**Output (Edit):** The system record is updated. All workflows that include the system reflect the updated name and details.

**Output (Delete):** The system is removed from the inventory. If the system is part of one or more workflows, the delete is blocked and Flowark displays a message listing which workflows reference this system.

**Flow (Edit):** User navigates to Systems → finds the system → clicks Edit → modifies fields in the form → clicks Save → updated system appears in the list.

**Flow (Delete):** User navigates to Systems → finds the system → clicks Delete → if the system is not in any workflow, a confirmation dialog appears → user confirms → system is removed. If the system is in one or more workflows, a warning is displayed listing the workflows → delete is blocked until the system is removed from those workflows.

**Success Criteria:** Edits are saved and reflected everywhere the system appears (inventory list, workflow editor, topology views). Deletion is prevented when the system is part of any workflow, with a clear message naming those workflows. Deletion of an unlinked system removes it completely.

**Failure Criteria:** Editing a system breaks its references in existing workflows. Deleting a system that is part of a workflow succeeds silently, leaving broken workflow definitions. The warning message does not name which workflows reference the system.

---

### PR-08: Workflow Definition — Manual Creation

**Description:** A user can define a new workflow by specifying an entry point (system, HTTP method, endpoint path), selecting systems from the inventory, and configuring enriched connections between them.

**Input:** Workflow name, description, entry point (entry system selected from inventory, HTTP method, endpoint path), optional favorite flag, optional tags, a list of systems (selected from the inventory), and enriched connections. Each connection specifies from-system, to-system, protocol, sync/async mode, request fields (identifier field, additional fields), response expectations (success codes, error codes, response fields), and an optional correlation mapping (upstream field → downstream field). A warning is shown when a connection has no correlation mapping defined.

**Output:** A saved workflow definition that appears in the workflows list and is available for selection during investigation.

**Flow:** User navigates to Workflows → clicks Create Workflow → enters name and description → optionally stars as favorite and adds tags → sets entry point (selects entry system, HTTP method, and endpoint path) → adds systems from inventory using a chip-based selector → defines enriched connections with expandable detail rows (request fields, response codes/fields, correlation mapping) → reviews correlation warnings for unmapped connections → clicks Save → workflow appears in the list.

**Success Criteria:** The workflow is saved with entry point, all systems, and enriched connections. It appears in the investigation dropdown (favorites appear in a separate optgroup). The topology view accurately reflects the defined connections with the entry point node highlighted. Removing a system from the workflow also removes its connections. Correlation warnings are displayed for connections missing a mapping but do not block saving.

**Failure Criteria:** A workflow is saved with no systems or no entry point. Connections reference systems not in the workflow. The workflow does not appear in the investigation dropdown after saving. Correlation warnings are suppressed or missing for unmapped connections.

---

### PR-09: Workflow Definition — JSON Import

**Description:** A user can import one or more workflow definitions from a JSON file. The file contains an array of workflow objects, each representing a distinct API path.

**Input:** A JSON file containing an array of workflow objects. Each object includes a name, description, entry point (system, method, endpoint), optional tags, systems, and enriched connections (with request fields, response expectations, and correlation mappings).

**Output:** A validation summary showing how many workflows were found in the JSON array, with a per-workflow checkbox list showing each workflow’s name, HTTP method, and endpoint. The user selects which workflows to import. Each selected workflow shows its referenced systems and flags any systems not yet in the inventory.

**Flow:** User navigates to Workflows → clicks Import → uploads or pastes JSON → Flowark validates the array structure → displays a summary (e.g., "3 workflows found in JSON") with a checkbox list of each workflow (name, method, endpoint, system count, connection count) → user selects which workflows to import → Flowark flags missing systems per workflow → user confirms → selected workflows are created.

**Success Criteria:** Valid JSON array produces correctly structured workflows for each selected item. Systems referenced in the JSON that exist in the inventory are linked. Systems not in the inventory are flagged with a clear warning per workflow. Invalid JSON or non-array structure is rejected with a clear error message. Partial selection (importing some but not all workflows from the array) works correctly.

**Failure Criteria:** Invalid JSON is silently accepted. A non-array JSON object is treated as valid. Systems not in the inventory are created without the user’s knowledge. The import produces workflows with broken connections or missing entry points.

---

### PR-10: Workflow Definition — AI-Assisted Extraction

**Description:** A user can extract multiple workflow definitions using their organization’s enterprise AI tool by copying a pre-built prompt from Flowark. The prompt instructs the AI to return a JSON array of workflow objects, one per discovered API path.

**Input:** The user clicks a button in Flowark to copy a prompt template. This prompt, when pasted into the user’s own AI tool (ChatGPT, Claude, Copilot, etc.), asks the AI to analyze the user’s architecture and produce a JSON array of workflow objects. Each object in the array includes the workflow name, entry point (system, HTTP method, endpoint), tags, systems, and enriched connections with request fields, response expectations, and correlation mappings.

**Output:** A copyable prompt template that includes instructions for the AI to output a Flowark-compatible JSON array of workflow definitions. The template specifies the enriched connection schema (request.identifier\_field, request.fields, response.success\_codes, response.error\_codes, response.fields, correlation.upstream\_field, correlation.downstream\_field). The user then imports the resulting JSON array using PR-09.

**Flow:** User navigates to Workflows → clicks "Extract with AI" → Flowark displays a prompt template → user copies it → pastes it into their own AI tool along with their code or architecture documentation → AI generates a JSON array of workflows (one per API path discovered) → user copies the JSON back → imports it via PR-09 (array import with per-workflow selection).

**Success Criteria:** The prompt template is clear, self-contained, and produces a valid Flowark JSON array when used with any major AI tool. Each workflow in the array has a complete entry point and enriched connections. The generated JSON array can be imported through the standard array import flow (PR-09).

**Failure Criteria:** The prompt template produces JSON in a format Flowark cannot parse. The template does not instruct the AI to return an array, causing single-object output. The template references Flowark-specific terms the AI does not understand.

---

### PR-11: Workflow Topology View

**Description:** A user can view a visual representation of a workflow as a topology diagram showing systems as nodes and connections as edges, with the entry point system visually highlighted.

**Input:** A saved workflow definition.

**Output:** A visual topology diagram showing each system as a labeled node, with directed edges showing the connections between systems. The entry point node is visually distinguished (e.g., accent border or icon) and labeled with the HTTP method and endpoint. Edge labels show the protocol and mode (sync/async). Edges with correlation mappings show a link icon; edges without show a warning icon.

**Flow:** User navigates to Workflows → selects a workflow → clicks View Topology → the topology diagram is displayed.

**Success Criteria:** Every system in the workflow appears as a node. The entry point node is visually distinguished. Every connection appears as a directed edge with correlation status indicated. The diagram is readable for workflows with up to 20 systems. Node positions are automatically calculated for clarity.

**Failure Criteria:** Systems or connections are missing from the diagram. The diagram is unreadable due to overlapping nodes. The diagram does not match the workflow definition.

---

### PR-12: Workflow — Edit and Delete

**Description:** A user can edit an existing workflow (rename it, change its description, update its entry point, toggle favorite, manage tags, add or remove systems, add or modify enriched connections including correlation mappings) or delete a workflow entirely.

**Input (Edit):** Updated workflow name, description, entry point (system, method, endpoint), favorite flag, tags, systems list, or enriched connections (request fields, response expectations, correlation mappings).

**Input (Delete):** Confirmation that the user wants to delete the selected workflow.

**Output (Edit):** The workflow is updated. The topology view reflects the changes. The updated workflow is available in the investigation dropdown.

**Output (Delete):** The workflow is removed from the list and is no longer available for selection during investigations. Systems that were part of the workflow remain in the inventory unaffected.

**Flow (Edit):** User navigates to Workflows → selects a workflow → clicks Edit → modifies name, description, systems, or connections in the editor → clicks Save → workflow is updated.

**Flow (Delete):** User navigates to Workflows → selects a workflow → clicks Remove → a confirmation dialog appears → user confirms → workflow is deleted.

**Success Criteria:** Edited workflows are immediately reflected in the investigation dropdown, topology view, and workflow list. Deleting a workflow does not affect the systems in the inventory. The confirmation dialog for deletion clearly names the workflow being deleted.

**Failure Criteria:** Editing a workflow corrupts its connections or loses systems. Deleting a workflow also removes its systems from the inventory. No confirmation is shown before deletion.

---

### PR-13: Dashboard Links Registry

> Replaced by embedded `dashboards[]` (see the update above); the scenarios below still describe the behaviour.

**Description:** A user can register links to existing APM dashboards, Grafana boards, status pages, and vendor health URLs so that anyone investigating an issue can jump to the relevant dashboard.

**Input:** Dashboard name, URL, the system it belongs to, the environment, the tool type, an optional workflow tag (to associate the dashboard with a specific workflow), and an optional description.

**Output:** The link is saved and appears in the Dashboard Links list, organized by system and environment. If a workflow tag is set, the link also appears in investigation results when that workflow is selected. It is also available as a quick-access link during all investigations.

**Flow:** User navigates to Dashboard Links → clicks Add Link → fills in the details → clicks Save → link appears in the list.

**Success Criteria:** Links are saved and organized by system. Clicking a dashboard link opens the correct URL in a new tab. Links can be edited and removed.

**Failure Criteria:** Links are saved with invalid URLs. Links are not associated with the correct system or environment.

---

### PR-14: Dashboard Links — Bulk Import

> Replaced by importing a product definition document (`PUT .../configuration`), which carries dashboards.

**Description:** A user can import multiple dashboard links at once from a structured file.

**Input:** A YAML, JSON, Excel, Google Sheets export, or CSV file containing dashboard link definitions.

**Output:** A validation summary showing successful imports, errors, and duplicates.

**Flow:** User navigates to Dashboard Links → clicks Import → uploads file → Flowark validates → displays summary → user confirms → links are added.

**Success Criteria:** Valid links are imported and correctly associated with their systems. Invalid entries are reported with actionable error messages.

**Failure Criteria:** The import silently drops valid entries. Links are associated with wrong systems.

---

### PR-15: Setup Wizard

**Description:** A first-time user is guided through a six-step wizard that produces a working Flowark configuration.

**Input:** Step 1: Load the product from a JSON definition (optional; validate, dry run, apply; readable and raw schema view). Step 2: Product name, description, environments and teams. Step 3: Investigation mode (Links-Only in MVP). Step 4: Tools: what each is for (log aggregator, APM only, APM and traces, traces only, metrics), a default address, and the address mode (same everywhere, production and non-production, per environment). Step 5: Attributes (log fields from samples, saved on the objects they belong to). Step 6: Review summary with readiness checks. Every step offers Back, Save and Save and continue.

**Output:** A saved configuration that includes the product name, selected tools with their base URLs, and default settings (identifier fields are stored on the systems). The user can start investigating immediately after completing the wizard.

**Flow:** User opens Flowark for the first time → the Setup Wizard launches → user completes all six steps → clicks Finish → configuration is saved → user is taken to the Investigate screen.

**Success Criteria:** Completing the wizard produces a valid, usable configuration. The user can modify any wizard choices later in Settings. The wizard can be re-run to reconfigure. Each step validates its inputs before allowing the user to proceed.

**Failure Criteria:** The wizard completes but produces an invalid configuration. The user cannot go back to change a previous step. The wizard does not save intermediate progress if the user navigates away.

---

### PR-16: Settings Management

**Description:** A user can view and modify all Flowark configuration through a structured settings interface.

**Input:** Setting changes across three tiers: Essential (product name, default environment, default tool, investigation mode; environments with label and multi-region; teams with a contact e-mail), Analysis (connector configurations, PII masking rules), Advanced (AI model selection, API keys, deployment options). In the MVP Analysis and Advanced are visible but greyed out.

**Output:** Updated configuration that takes effect immediately or after a restart, as indicated.

**Flow:** User navigates to Settings → selects a category from the sidebar → modifies settings → clicks Save → changes are applied.

**Success Criteria:** All settings are organized into the three tiers. Changes are validated before saving (e.g., API keys are checked for format, URLs are validated). Essential settings are sufficient for a basic setup; Analysis and Advanced settings are available but not required.

**Failure Criteria:** Invalid settings are saved without validation. Changing a setting breaks existing workflows or investigations. Settings are not organized into tiers, overwhelming new users.

### PR-17: Attributes & Tools *(designed, not yet built)*

**Description:** A user sees, edits and learns the attributes each tool needs to find a system's logs, service and traces, and sees the final link per tool for a system or for every system of a workflow.

**Input:** Optional filters (system, workflow, tool, environment, region). Either the attributes already stored (Pull from product), a pasted sample (application log, JSON log, access log, or a search query), or a template. Edits to field name, value, meaning (role), owning object, tools it applies to, and scope.

**Output:** Attribute fields saved on the right objects (tool, environment, platform, product, system, workflow) in one transaction; per system and tool entry, the effective fields (which layer wins) and the final links by kind: log search, service health, trace.

**Flow:** User opens Attributes & Tools → Learn from logs: pulls the product's attributes or pastes a sample → reviews the suggested meaning and owner of each field → saves → System attributes & query: picks a system, tool and environment → reviews or edits each attribute inline → copies or opens the final link.

**Success Criteria:** Suggestions are deterministic and explained (no AI in the MVP, nothing sent to a tool). Without a system only what is common to every system is shown. Only the product's tools with an address in the environment are shown. A tool used for logs and APM is configured as two tool entries; attributes bind to an entry. The same links appear in Investigate.

**Failure Criteria:** A field is saved on the wrong object without the user seeing it. A link is built for a tool without an address in that environment. Changing a vendor's link format changes existing links without the user choosing a new dialect version.

### PR-18: Data Export for Persistence *(designed, not yet built)*

**Description:** A user can export **everything in Flowark's own database** as a SQL script for a chosen target database, so that work done in a database meant for trying Flowark (the default in-memory H2, H2 file or SQLite, as in a demo container or on a laptop) can be moved once into a production-grade relational database (PostgreSQL, MySQL and its variants, Oracle) without entering it again. H2 and SQLite are only for trying Flowark, so they are never a target. This is a one-time move of the whole database, not a per-product feature: the product definition JSON (`/configuration`) already covers one product and is applied through the API. The Data export page also tells the user when the database Flowark runs on is meant for trying only; nothing is shown on other screens, such as Investigate.

**Input:** Only two choices.
- Target database: **PostgreSQL** (14 or later, including managed services such as Amazon RDS, Azure Database and Cloud SQL), **MySQL and its variants** (MySQL 8, MariaDB 10.6 or later, Amazon Aurora MySQL, Percona Server) or **Oracle** (19c or later, including Autonomous Database). No other targets. The statements follow the target's syntax: quoting, booleans, timestamps, how long text is written, how id counters are reset.
- Content: **data only** (default; the target already has Flowark's tables because Flowark was started on it once) or **schema and data** (the script also creates the tables and records Flowark's migration history, so a completely empty target works and Flowark does not migrate it again).

There is nothing else to configure. The script always contains every row of the database with its original id, runs in one transaction, and resets the id counters afterwards. It never contains a secret.

**Output:**
- A UTF-8 `.sql` file with a header (Flowark version, schema version, time, source and target database, row count) and, as its last line, the SHA-256 checksum of everything above it. Statements are ordered parents before children and keep the original ids, so foreign keys hold. Text is escaped for the target dialect.
- A preview of the script, and the number of rows per table, so the user can compare them with the target after loading.
- Step-by-step loading instructions for the chosen target (command line and Docker).
- On the Data export page, a warning when the current database is H2 or SQLite ("your data is lost when Flowark stops" for in-memory H2), and the current database type, its location and what it holds. No notice on other screens.

**Flow:** User opens Data export (Account section) → sees where the data is now and what it holds → chooses the target database and the content → previews the script and the row counts → downloads or copies the script → follows the loading steps (start the target database; with *data only*, start Flowark on it once so it creates the tables; run the script; restart Flowark) → opens Data export again and sees the same row counts on the new database.

**Success Criteria:**
- The script loads into an empty target database in one transaction: all of it, or nothing, with no foreign key or unique violation.
- After loading, Flowark on the target database shows the same organizations, products, systems, workflows and attributes, and exporting from the target gives the same row counts as the source.
- A Flowark that runs on the new database runs in UTC (containers do): Flowark stores UTC times, and the export writes the UTC time Flowark shows.
- Export is read-only: it never changes the source database, and **Flowark never connects to the target database**. The script is the only output, loaded by the user with their own tools and credentials.
- Large databases are streamed, not built in memory; the file is complete or the download fails.
- The script never contains a secret. Secrets are kept in the company's vault, not in the database, so there is nothing to export or to decrypt on the new database.
- Statements for each target dialect are checked by tests that load the script into a real database of that kind (PostgreSQL, MySQL, MariaDB, Oracle) and compare the content.
- On MySQL and Oracle, resetting id counters is DDL and cannot be part of the transaction: it runs after the commit, and is the only step outside it.

**Failure Criteria:** A row is missing or changed after loading. Ids change, so references break. Id counters are not reset, so the first new record collides with an existing id. A long JSON value is cut at a database's limit (Oracle literals). A secret is in the export. The export changes the source. The script is for another dialect than the one chosen.

**Prerequisite:** A script is only useful if Flowark can run on the target. Today Flowark supports H2, SQLite and PostgreSQL. MySQL (with MariaDB and Aurora) and Oracle support is therefore part of this requirement: a database profile, the Flyway migrations for each (kept in step with the existing ones), and the export dialect.

**Decided:**
- Script only: Flowark never writes into another database or holds its password (this keeps Flowark read-only toward everything but its own storage). No "copy straight into a database" option.
- Whole database only: no export per product, no choosing organizations or products, no leaving out the demo data. The feature is a one-time move, so it has few options.
- Secrets are never stored in Flowark's database (they come from the company vault), so the export has no secrets and no secret key to carry over. The one legacy column, `product_settings.ai_api_key_encrypted`, is written as empty.
- Targets are PostgreSQL, MySQL and variants, and Oracle only. SQLite and H2 are for trying Flowark, so moving to them makes no sense.
- The in-memory warning is on the Data export page only, not on Investigate or other screens.
- "Schema and data" includes Flyway's history table, so Flowark recognises a database made from the script.

---

### PR-19: Investigate in Plain Words (AI Assisted mode) *(built in part: see docs/design/ai-agents.md)*

**Description:** In AI Assisted mode a user asks in their own words ("what happened to order ORD-F58611?") and Flowark reads the product's log and APM tools itself, read-only, and answers per system. The answer is the same investigation the fields form gives, with a status per system added, and the original tool links in every row.

**Input:** A question; the environment and time range (default: last hour). Optional pre-filled identifier, workflow or system.

**Output:** A summary on top (verdict, headline, likely cause and impact when something failed, tokens and cost); then one row per system, as in the fields form: status with confidence, one line, source chips, the first evidence lines, and the links to logs, health, trace and dashboards.

**Flow:** The user asks in AI Assist (the card on Investigate; the fields form is called Manual search). The orchestrator understands the question and decides the identifier kind (object id by default, correlation id when stated) → asks Flowark for the workflow and the queries → plans → the log, trace and health reads run per system with no model call and are judged by rules in code → the orchestrator words the summary.

**Success Criteria:**
- **Same data as the fields form.** For the same scope (identifier and its kind, workflow, system, environment, window) the plain-words result lists the same systems and the same links, and every query the agent runs is one Flowark built (the agent never writes a vendor query). A test compares the two for every investigation mode.
- **The identifier is searched as typed, wherever it can be.** The first query per system looks for it in the correlation field or as free text in the log message (object ids are usually only in the text). The correlation id found in the first lines is then used, exactly, for the systems that returned nothing, and the answer names both ids. An id typed as a correlation id that finds nothing is searched as free text. "Nothing found" is never said after trying one form only.
- **Systems that do not log are not reported as problems.** Databases, brokers, storage, caches, clusters and load balancers are judged from dashboards, monitors, open problems and metrics only; with no source they show "Not read" (grey), never Unknown, and are not counted in the headline.
- **A success is stated as a success.** When no application shows an error and at least one is confirmed ok, the headline says so with its evidence. "Could not be confirmed" is only for the case where no application has evidence either way. Likely cause and impact appear only for a failure or an effect.
- **One short line per system.** At most 110 characters; detail lives in the incident summary and the evidence block.
- **AI only where it adds value.** A model is called to understand the question, to plan and to word the summary. The reads and the ok/failed judgement per system run in code and spend no tokens. Tokens and cost are shown under the answer and written to the logs.
- Read-only toward every tool; a credential that can write is refused; secrets only as references; log text is masked and treated as data.
- A tool read that hangs ends in a timeout inside the run's time budget; the rows that were not checked say so and keep their links.
- **It asks when it does not understand.** The orchestrator may ask as many clarifying questions as it needs (up to 4 per run), one at a time, each with buttons and a "Something else" text box, each narrowing the question toward a query that is easy to run (system or workflow, kind of problem, id, time window). It never asks what it already knows or repeats a question; after the cap it states its assumptions and proceeds, or says plainly what it could not understand and how to ask.
- Links-Only products and environments with AI switched off get the fields form's links and a reason, never an error.

**Failure Criteria:** The orchestrator guesses instead of asking when the question names nothing runnable, or asks the same question twice, or asks more than the cap. A system or link appears in the fields form but not in the plain-words result (or the other way round). An order number is searched only as a correlation id. A healthy order is described as an incident because databases or Kafka have no logs. A model is called for each system. A secret appears in a log, an event or the database. A run never ends.

**Decided:** see "Phase two: agents" and "Modes" in `docs/post-mvp-decisions.md` and sections 4c and 10 of `docs/design/ai-agents.md`.

---

## Success Metrics

These metrics define whether Flowark is delivering value. They are measured from the MVP onward and evolve as new phases ship.

**MVP (v0.1) Metrics**

- **Time to first investigation.** A new user completes the Setup Wizard and runs their first investigation within 30 minutes of installing Flowark.
- **Deep link accuracy.** 100% of generated deep links open the correct tool with the correct search parameters pre-filled. A broken or misdirected link is a product defect.
- **System coverage.** The percentage of systems in a workflow that have a working deep link configured. Target: teams achieve 80% coverage of their critical workflows within the first week.
- **Investigation speed.** A Links-Only investigation returns results within 2 seconds of the user clicking Investigate.
- **Adoption breadth.** Number of distinct workflows defined and number of systems registered, as indicators of how deeply a team has adopted Flowark.
- **Import success rate.** At least 90% of rows in a bulk import file (systems, dashboard links) are successfully imported on the first attempt, with clear error reporting for the remainder.

**Phase 2 (v0.2) Metrics**

- **Mean time to evidence.** A Deterministic investigation returns the first piece of evidence from a source system within 10 seconds.
- **Evidence accuracy.** At least 95% of evidence items marked as "Confirmed" are verified as correct when manually checked against the source system.
- **Connector reliability.** Each connector maintains 99% uptime during investigations, with clear error messages when a source system is unreachable.

**Phase 3 (v0.3) Metrics**

- **AI suggestion relevance.** At least 80% of AI-generated root cause suggestions are rated as "helpful" or "correct" by the investigating team.
- **PII masking completeness.** 100% of PII patterns defined by the team are masked before any data reaches the AI model. Zero PII leakage.
- **Investigation resolution rate.** The percentage of investigations where Flowark's AI suggestions lead the team directly to the root cause without additional manual investigation.

**Overall Product Metrics**

- **Mean time to resolution (MTTR).** Reduction in the average time from incident detection to root cause identification, compared to the team's baseline before Flowark. Target: 40% reduction within 3 months of adoption.
- **Escalation reduction.** Reduction in the percentage of investigations that escalate from L1 to L2 or from L2 to L3 support, because the investigating team can find the answer themselves. Target: 25% reduction.
- **Open-source community engagement.** Number of GitHub stars, forks, contributor PRs, and community-built connectors as indicators of project health and adoption.
