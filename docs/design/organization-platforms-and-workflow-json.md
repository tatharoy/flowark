# Organization platforms, product organization, Setup and workflow JSON: design

**Status (2026-12-04): implemented** (organization platforms, JSON definitions, Setup). Where the code differs from this
design, `docs/decisions.md` wins.

- UI wireframes: `docs/wireframes/flowark-organization-platforms.html` (five screens, pick one with the buttons at the top)
- Rebuild from the web app's current stylesheet: `python docs/wireframes/src/build-mocks.py`
- Follows the organization model already built (see "Organization scope" in `docs/decisions.md`): environments and
  tools belong to the organization and each product chooses the ones it uses.

Three changes, in order of size:

1. Platforms move to the organization, like tools and environments, with one addition: a platform can be private to a
   single product.
2. A new product names its organization in the UI (the API already takes it).
3. Platforms, systems and workflows can each be added and edited by hand (Manual) or as JSON, on their own pages and
   on Organization → Platforms. Either way the result is part of the one product definition document. There is no
   drag-and-drop flow editor.

## 1. Platforms owned by the organization

### Concepts

| Concept | Meaning |
|---|---|
| Shared platform | Owned by the organization (`ownerProductId` empty). Approved once, for example "Azure AKS cluster" or "AWS Lambda", with its locations, environments, attributes and dashboards. Any product of the organization can use it. |
| Private platform | Owned by one product (`ownerProductId` set). Only that product sees and uses it. For the rare platform no other product runs on. It stays private: a platform for several products is created on the Organization page. |
| Uses | A product uses a shared platform through a link row, like tools and environments. A private platform is always used by its owner. |
| Product override | A product's own attribute entries on a shared platform it uses, for example its own `kubernetes.namespace` on a shared cluster. Applied right after the platform's own entries, in the same layer, so they win by field name. Addresses, locations, environments and dashboards stay the organization's. |
| Names | Unique within the organization, across shared and private platforms (case-insensitive), so a name always means one platform. |
| Environments | A shared platform lists organization environments (empty = all). For a product, a platform exists in the environments that are in both the platform's list and the product's chosen environments. |

### Model changes (additive)

| Record | Change |
|---|---|
| `PlatformDto` | New `organizationId`, `ownerProductId` (null = shared), `productIds` (products that use it), `productAttributes` (this product's own attribute entries on a shared platform; empty on a private one). |
| `PlatformRequest` | No change. Where the platform goes is decided by the path (see below). |
| `ProductScopeDto` | New `platforms` list (`ScopeItemDto`). |
| `ScopeItemDto` | New `privateToProduct` (true for a product's own private platform; it cannot be un-used, only deleted). |
| `ProductDto` | New `platformIds` (shared platforms used plus private ones). |
| `AttributeChange` / `AttributeRow` | New owner type `product_platform` (the product's own entries on a shared platform). |

### Endpoints

| Method | Path | operationId | Purpose |
|---|---|---|---|
| GET | `/organizations/{organizationId}/platforms` | `listOrganizationPlatforms` | Shared platforms of the organization, by name, each with `productIds`. Private platforms are not listed here. |
| POST | `/organizations/{organizationId}/platforms` | `createOrganizationPlatform` | Creates a shared platform. No product uses it yet. 409 on a name already in the organization. |
| GET/PUT | `/organizations/{organizationId}/platforms/{id}` | `getOrganizationPlatform`, `updateOrganizationPlatform` | Read or change a shared platform; the change applies to every product that uses it. |
| DELETE | `/organizations/{organizationId}/platforms/{id}` | `deleteOrganizationPlatform` | 409 while a product uses it or a system runs on it; `details` names them. |
| GET | `/products/{productId}/platforms` (changed) | `listPlatforms` | Shared platforms the product uses plus its private ones; each says `ownerProductId`. |
| POST | `/products/{productId}/platforms` (changed) | `createPlatform` | Creates a platform **private to this product**. 409 on a name already in the organization. |
| PUT | `/products/{productId}/platforms/{id}` (changed) | `updatePlatform` | Private platform: full update. Shared platform: 409 "shared platform, change it in the organization" (the product's own values go through the scope override). |
| DELETE | `/products/{productId}/platforms/{id}` (changed) | `deletePlatform` | Private: deletes it. Shared: removes it from this product only (and the product's own values for it); the organization keeps it. Both 409 while a system of the product runs on it; `details` names the systems. |
| GET | `/products/{productId}/scope` (changed) | `getProductScope` | Also lists `platforms`: the organization's shared platforms (used or not) and the product's private ones. The Platforms page's "Use an organization platform" dialog lists the unused shared ones from here. |
| PUT | `/products/{productId}/scope/platforms/{id}` | `usePlatform` | Starts using a shared platform, or replaces the product's own attribute entries for it. Body optional (`ScopeItemRequest`). |
| DELETE | `/products/{productId}/scope/platforms/{id}` | `stopUsingPlatform` | Stops using a shared platform. 409 while a system of the product runs on it. 400 for a private platform (delete it instead). |

Unchanged rules that now read through the organization: `SystemRequest.platformId` must be a platform the product
uses or owns (400 otherwise); systems, investigations, the attributes view and the topology read platforms through
`PlatformCatalog` (product-keyed side returns used + private, with the override merged into the platform layer).

### Resolution

Layer order stays tool, environment, platform, product, system, workflow. Inside the platform layer: the platform's own
entries first, then the product's override for that platform (shared platforms only), the same way tools and
environments already work. Private platforms have no override: their own entries are the product's.

### Migration (V11, H2 and SQLite)

1. `platforms` gains `organization_id` and `owner_product_id`; new table `product_platforms` (product, platform,
   attributes, unique pair).
2. Every existing platform becomes a **shared** platform of its product's organization, used by that product. Nothing
   becomes private automatically.
3. Same-named platforms of different products merge when deployment model, provider, type, locations and environments
   (after the V9 environment merge) are equal; a merged copy's attributes become that product's override. A differing
   copy is renamed `Name (Product)`.
4. Every `platformId` (systems) and every platform id inside stored JSON is moved to the kept id. SQLite rebuilds the
   `platforms` table, as V10 did for environments and tools.

### Product definition document

A product's `platforms` entries keep their full definition and gain an optional `private: true`. On apply, a name the
organization already has is used (its fields, if different, give a warning and are not overwritten); a new name with
`private: true` is created private, without it shared. `prune` stops using shared platforms and deletes private ones.

### Screens

- **Organization → Platforms** (new tab): the shared platforms, with today's platform editor. Delete is off while a
  product uses a platform.
- **Setup → Product**: no platforms. Setup ends after Tools; its summary points to Platforms, Systems and Workflows.
- **Platforms** (product page): every platform the product uses, marked *Organization* or *This product only*, with
  the usual edit and delete icons.
  - Edit: an organization platform opens only this product's own attribute values (shown next to the organization's
    values); a private platform opens the full editor.
  - Delete: an organization platform is removed from this product only; a private one is deleted.
  - "Use an organization platform" lists the organization's shared platforms this product does not use yet.
    "+ Add a private platform" creates one for this product only. There is no "share with organization" action.
- **Every delete asks first**, in an in-app dialog (not the browser's confirm box) that says what will happen: removed
  from this product, or deleted for good. When systems still run on the platform the dialog lists them and offers only
  OK. The same dialog is used for every delete in the app.
- **Systems**: the platform list is grouped by owner (*Organization*, *This product only*). **Deployed in** moves right
  under the platform and starts on **All**: every environment where the platform runs and the product is used. Untick
  All to pick some of those environments. All sends an empty `environmentIds`, as today. Changing the platform resets
  it to All.

## 2. Organization of a new product

No API change: `POST /api/v1/products` already takes `organizationId` (optional while there is one organization).

- The new-product form gets an **Organization** dropdown, pre-selected when opened from an organization's Products tab
  and hidden when there is only one organization. A "+ New product" entry at the bottom of the sidebar product picker
  opens the same form.
- The sidebar product picker groups products by organization when there are two or more.
- Settings → Product shows the organization read-only (a product never moves).

## 3. Manual or JSON on every configuration page

### Setup

Unchanged at five steps: Load, Product, Mode, Tools, Summary. A whole product (platforms, systems and workflows
included) can still be loaded as one JSON in step 1. After Tools the first setup is done; the Summary says what comes
next (Platforms, then Systems, then optional Workflows) with a link to each page.

### Pages

The same pattern on **Platforms** (product), **Organization → Platforms**, **Systems** and **Workflows**:

| Where | What |
|---|---|
| Page header | **Add**: **Manual** (today's form) or **Upload JSON**. |
| Upload JSON | Opens the **<Kind> definition** card, laid out like the product definition (Setup step 1): **How is the JSON formatted?** (the same drawer, showing only this object's part of the product schema, readable and raw), **Load current definition** (every item of the page as one list), **Upload .json**, **Mode** (*merge*: keep what is not mentioned; *sync*: delete what is not mentioned, after ticking "I understand items not in the document will be deleted"), then **Validate**, **Dry run** and **Apply**. One object or a list. Items are matched by name: *create*, *update*, *unchanged* or (sync) *delete*, with what changes. Applying is one transaction. |
| Each row | `{ }` **Edit as JSON**, pencil (**Manual**), delete. Edit as JSON shows the item as it is saved now; Validate, then Save. It keeps the id, so it can rename. |
| Product platforms | JSON only for the product's **private** platforms: Load current and sync cover only those. An organization platform has no `{ }` and an upload naming one is refused ("change it in Organizations"); its own values stay on the pencil. |
| Sync deletes | Never deletes what is still used: a system in a workflow, a private platform that runs systems, an organization platform a product uses. Validate reports each as an error, so nothing changes. |
| Workflows | An upload or edit that names systems not in the inventory asks for a platform to create them on (marked for review), as the import does today. The AI prompt card stays. |

**Deterministic JSON:** the same item always gives the same text: fixed key order, names instead of ids (platform,
environments, tools, systems), no generated fields (`id`, counts, `productIds`). Each item is exactly the product
schema's `$defs.platform`, `$defs.system` or `$defs.workflow` object (without `id`), so it can be copied between a page
and the product JSON. Loading the current definition and validating it unchanged reports every item *unchanged*.

| Kind | Fields, in order |
|---|---|
| Platform | `name`, `description`, `deploymentModel`, `provider`, `type`, `locations[{name,label,default}]`, `environments[names]`, `attributes`, `dashboards`, `metadata` |
| System | `name`, `description`, `type`, `platform` (name), `environments` (names; left out = everywhere the platform runs), `excludedTools` (names), `attributes`, `dashboards`, `metadata` |
| Workflow | `name`, `description`, `entryPoint{system,method,endpoint}`, `tags`, `systems[names]`, `connections[{from,to,protocol,mode,label,request,response,correlationMapping,logHints,environments}]`, `attributes`, `dashboards`, `metadata` |

In `attributes` and `dashboards`, `tool` and `environment` are names.

### Validation (API)

Every Validate, Apply and Save is checked by the API against the product definition JSON Schema plus reference rules
**before anything changes**; on any error nothing is written. Messages say where and what, for example
`[1] refund-svc: unknown platform 'Nowhere' (this product uses: AWS EKS cluster, Stripe)`,
`Create Payment connections[0]: 'protocol' must be one of http, https, …, not 'carrier_pigeon'`,
`unknown field 'colour' (allowed: name, description, …)`, or `The content is not valid JSON: <parser message>`.
Rules: object shape and known fields only; required fields; enum values; names of platforms, environments, tools and
systems exist; a name appears once per upload; a rename does not clash; one default location; dashboards need a name
and an http(s) URL.

### Endpoints (new)

`{base}` is `/organizations/{organizationId}/platforms`, `/products/{productId}/platforms` (private platforms),
`/products/{productId}/systems` or `/products/{productId}/workflows`.

| Method | Path | Body | Returns |
|---|---|---|---|
| GET | `{base}/definitions` | | Every item as a JSON list (Load current definition). Under a product, platforms means private ones only. |
| GET | `{base}/{id}/definition` | | The item's JSON (404 for an organization platform under a product). |
| POST | `{base}/definitions/validate` | `DefinitionRequest {content, mode?, createMissingSystems?, platformId?}` | `DefinitionPreview {valid, errors[], items[{name, action, changes[]}], missingSystems[], mode}`; `action` is create, update, unchanged or delete. Never writes. |
| PUT | `{base}/definitions` | same, plus `dryRun?`, `prune?` | `dryRun`: the preview, nothing written. Otherwise upserts by name and, in sync mode, deletes what the document does not mention (400 unless `prune`); all or nothing. 400 with `details` = the errors; 409 when workflow systems are missing and `createMissingSystems` is not set. Returns the preview with `applied: true`. |
| POST | `{base}/{id}/definition/validate` | same (one object) | Preview for replacing that item. |
| PUT | `{base}/{id}/definition` | same (one object) | Replaces the item (same id). Same 400/409 rules. |

Model (additive): `DefinitionRequest`, `DefinitionPreview`. Validation uses the product definition schema's own
`$defs` (one object or a list of them); `GET /schemas/product-definition` already serves it, so the drawer needs no new
endpoint. The existing `/workflows/import` endpoints stay for
the AI prompt flow and older clients.
