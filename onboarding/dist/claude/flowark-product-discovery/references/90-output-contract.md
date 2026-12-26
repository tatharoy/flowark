# Output contract

Produce these files. When you cannot write files (for example in a browser chat), print each one in a fenced
block, with its file name on the line above.

| File | Content | Loaded into Flowark? |
|---|---|---|
| `flowark-product.json` | the product: its platforms, systems, workflows and, where found, product-wide log fields | yes, in one go |
| `discovery-report.md` | evidence, decisions, open questions | no |

Nothing else is a file for the user. `resourcesUsed` and the entry `registry` stay in the checkpoint.

## `flowark-product.json`

One JSON **object**: a Flowark product definition document (`flowark/v1`).

```json
{
  "version": "flowark/v1",
  "product": "Order Management",
  "attributes": [
    { "type": "logging", "tool": "Splunk", "fields": [ { "name": "index", "value": "ord_prod", "environment": "prod", "role": "index" } ] }
  ],
  "platforms": [
    { "name": "AWS EKS ord-prod", "deploymentModel": "cloud", "provider": "aws", "type": "kubernetes",
      "environments": ["prod"], "metadata": { "technology": "Amazon EKS" } }
  ],
  "systems": [
    { "name": "order-api", "description": "Takes and tracks orders.", "type": "application", "platform": "AWS EKS ord-prod",
      "metadata": { "owner": "@acme/orders-team", "kind": "service", "boundary": "internal" } },
    { "name": "PostgreSQL orders-db", "type": "database", "platform": "AWS RDS eu-west-1",
      "metadata": { "owner": "@acme/orders-team", "kind": "postgresql", "boundary": "internal" } }
  ],
  "workflows": [
    { "name": "Create Order", "description": "Places an order and stores it.", "tags": ["orders", "public"],
      "entryPoint": { "system": "order-api", "type": "http", "method": "POST", "endpoint": "/orders" },
      "systems": ["order-api", "PostgreSQL orders-db"],
      "connections": [
        { "from": "order-api", "to": "PostgreSQL orders-db", "protocol": "database_write", "mode": "sync",
          "label": "sales.orders", "request": { "identifierField": "X-Correlation-ID" } }
      ],
      "metadata": { "owner": "@acme/orders-team", "entryId": "order-api http POST /orders" } }
  ]
}
```

- `version` is always `"flowark/v1"`. `product` is the product's name **exactly** as in `flowark-context.json` (or as
  the user gave it): loading a document with another name renames the product in Flowark.
- Top-level keys, in this order: `version`, `product`, `attributes`, `platforms`, `systems`, `workflows`. Leave out a
  section that is empty.
- **Never write** `environments`, `tools`, `id`, `description`, `investigationModeDefault`, `setupCompleted`,
  `defaultTool`, `dashboards` or `metadata` at the top level. Environments and tools belong to the organization and
  are set up in Flowark; you only refer to them **by name**.
- **Strict JSON.** No comments, no trailing commas, no placeholders like `<TODO>`, and no `null` where a key can
  simply be left out.
- **Names, never ids:** no `id`, `platformId`, `toolId`, `environmentId`, `systemIds`, `fromSystemId` or
  `entrySystemId` anywhere.
- Leave out empty optional keys: no `"attributes": []`, no `"metadata": {}`.

### `attributes` (product-wide log fields, optional)

Fields that are the same for **every** system of the product, in the shape of `systems-60-attributes-and-metadata`:
for example one Splunk index or one Elastic data view for the whole product, or an environment tag. Write an entry
only when a file shows the value or the user confirmed it; a field you are not sure about goes to the report. Fields of
one platform or one system stay on that platform or system. Leave `attributes` out when `flowark-context.json`
already has product attributes, unless the user asks you to update them.

### `platforms`

New platforms only. A platform that already exists in Flowark (in `flowark-context.json`, or named by the user) is
referenced by name from the systems and **not repeated**. Key order: `name`, `description`, `deploymentModel`,
`provider`, `type`, `locations`, `environments`, `attributes`, `metadata`.

| Key | Required | Rule |
|---|---|---|
| `name` | yes | unique in the organization, 1–255 characters |
| `description` | no | one sentence: what it is and who runs it |
| `deploymentModel` | yes | `cloud`, `saas`, `on-prem`, `other` |
| `provider` | only when cloud | `azure`, `aws`, `gcp`, `other`; must be left out when the model is not `cloud` |
| `type` | no, but always set it | the kind of platform from `systems-30-platform-detection` (`kubernetes`, `serverless`, `relational_database`, `crm`...); never a vendor name; for `other`, `metadata.technology` is required |
| `locations` | no | `[{ "name", "label"?, "default"? }]`, at most one `default: true` |
| `environments` | no | Flowark environment names; leave out when the platform is in all of them |
| `attributes` | no | fields shared by every system on the platform (`systems-60-attributes-and-metadata`) |
| `metadata` | no | `technology` (the vendor product, recommended), `owner`, `account`, `subscription`, `project` |

A platform in this file becomes the product's own platform. When the user says a platform is shared by several
products, say so in the report: a Flowark administrator creates it once under Organizations → Platforms, and the
systems refer to it by name.

### `systems`

Every system of the product. Key order: `name`, `description`, `type`, `platform`, `environments`, `attributes`,
`metadata`.

| Key | Required | Rule |
|---|---|---|
| `name` | yes | unique in the product (case-insensitive), 1–255 characters, never a topic, queue, table or bucket |
| `description` | no | one sentence: what it does, in the product's words (README first line, chart description) |
| `type` | yes | lowercase: `application`, `gateway`, `integration`, `database`, `cache`, `messaging`, `storage`, `other` |
| `platform` | yes | a platform name from `platforms`, or an existing platform |
| `environments` | no | only when the system runs in **fewer** environments than its platform |
| `attributes` | no | `systems-60-attributes-and-metadata`; `tool` names exactly as in Flowark |
| `metadata` | yes | at least `owner`, `kind`, `boundary`; see `systems-60-attributes-and-metadata` |

Do not emit `dashboards`, `excludedTools` or anything else that is not listed above. The user adds them in Flowark.

### `workflows`

One item per `edge` and `orphan` entry point. Key order: `name`, `description`, `tags`, `entryPoint`, `systems`,
`connections`, `metadata`. Inside a connection: `from`, `to`, `protocol`, `mode`, `label`, `request`, `response`,
`correlationMapping`, `logHints`, `environments` (see the example above). Do not output `dashboards` or `attributes`
on a workflow; the team adds them in Flowark.

| Rule | |
|---|---|
| every system named | is in the `systems` array of this file or already exists in Flowark, by its exact name |
| `entryPoint.system` | listed in the workflow's `systems` |
| `entryPoint.type` | always written |
| `entryPoint.method` | only for `http`, and required there |
| `systems` | every system named in `entryPoint` and `connections`, each one exactly once, in flow order |
| `connections` | both ends in `systems`. One connection per distinct (from, to, protocol, label); the same pair may have several connections with different labels |
| protocol matches the target | `database_*` targets a `database` system, `cache_*` a `cache` system, messaging protocols a `messaging` system, `object_storage_*` and `file_*` a `storage` system |
| `environments` | only when narrower than "everywhere" |

## `discovery-report.md`

Use these sections, in this order:

1. **Summary.** Repos scanned, skipped and failed; counts of platforms and systems, by type and boundary; entry points
   found, per class (edge, inlined, orphan, skip); workflows emitted, simple and complex; open questions left.
2. **Systems.** One table row per system: name, type, kind, platform, environments, boundary, evidence (one or more
   `repo:path#key`) and confidence (`high`, `medium`, `low`).
3. **Platforms.** The same, plus "matched an existing Flowark platform" when it did, and "shared by several products"
   when the user said so.
4. **Merges.** Which findings were merged into one system and why: the same endpoint, or the same deployable.
5. **Workflows.** Per workflow, the evidence chain (entry handler, then each boundary call, as `repo:path#symbol`)
   and any conditions.
6. **Inlined entries** (each entry and the workflows it appears in) and **skipped entries** (with the reason and the
   user's decision).
7. **Log fields to check against a sample log.** Every field you were not sure about, with your guess.
8. **Platforms of type `other`.** Each one with its `metadata.technology` and why no type fits.
9. **Excluded.** Libraries, test-only dependencies and infrastructure, each with a one-line reason.
10. **Open questions.** Numbered, with your suggested answer.

## Never in any output

- Passwords, tokens, keys, certificates, or connection strings with credentials (drop `user:password@` from a URL).
- The contents of `.env` files, Kubernetes `Secret` data or `local.settings.json` values.
- Personal data, beyond a team name or a team mailbox as the owner.

## Loading into Flowark

Tell the user exactly this, filling in the names:

1. **Check the names exist.** The environments and tools named in the file must already exist in Flowark
   (Organizations → Environments / Tools) and the product must use them.
2. **Load the file.** In Flowark, open the product → **Setup** → step 1 **Set up with AI** → "Bring the result back":
   upload or paste `flowark-product.json`. Keep the mode on **merge**. Press **Validate**, then **Dry run** and read the
   plan (on a first run expect only creates), then **Apply**. Everything is applied in one transaction: either the
   whole product loads or nothing does.
3. **Check a few.** Open two or three workflows: Topology, then Investigate with a real identifier.
4. **Check the log fields.** Open **Attributes & Tools** → **Check all systems**: Flowark runs each system's
   search in your tool and shows where nothing was found. Fix those, starting with the report's "Log fields to
   check". Anything can also be added or corrected by hand on the Platforms, Systems and Workflows pages.

**Merge** only adds and updates. Never suggest **sync** mode on a first onboarding: sync deletes what is not in the
file.
