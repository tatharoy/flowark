# Output contract

Produce these files. When you cannot write files (for example in a browser chat), print each one in a fenced
block, with its file name on the line above.

| File | Content | Uploaded? |
|---|---|---|
| `platforms.json` | new **shared** platforms, created in the organization | yes |
| `platforms-private.json` | new platforms private to this product; only when the user asked for any | yes |
| `systems.json` | every system of the product | yes |
| `resources-used.json` | workflow details per application | no; input for the workflows prompt |
| `discovery-report.md` | evidence, decisions, open questions | no |

## JSON rules

- **Strict JSON.** No comments, no trailing commas, no placeholders like `<TODO>`, and no `null` where a key can
  simply be left out.
- Each file is a JSON **array** of items. An item is the `platform` or `system` definition of the Flowark product
  definition schema (`flowark/v1`), using **names, never ids**: no `id`, `platformId`, `toolId` or `environmentId`.
- Leave out empty optional keys: no `"attributes": []`, no `"metadata": {}`.
- Keep keys in this order, so diffs are easy to read:
  - platforms: `name`, `description`, `deploymentModel`, `provider`, `type`, `locations`, `environments`,
    `attributes`, `metadata`
  - systems: `name`, `description`, `type`, `platform`, `environments`, `attributes`, `metadata`

### Platform item

| Key | Required | Rule |
|---|---|---|
| `name` | yes | unique in the organization, 1–255 characters |
| `description` | no | one sentence: what it is and who runs it |
| `deploymentModel` | yes | `cloud`, `saas`, `on-prem`, `other` |
| `provider` | only when cloud | `azure`, `aws`, `gcp`, `other`; must be left out when the model is not `cloud` |
| `type` | no, but always set it | the kind of platform from `30-platform-detection` (`kubernetes`, `serverless`, `relational_database`, `crm`...); never a vendor name; for `other`, `metadata.technology` is required |
| `locations` | no | `[{ "name", "label"?, "default"? }]`, at most one `default: true` |
| `environments` | no | Flowark environment names; leave out when the platform is in all of them |
| `attributes` | no | fields shared by every system on the platform (`60-attributes-and-metadata`) |
| `metadata` | no | `technology` (the vendor product, recommended), `owner`, `account`, `subscription`, `project` |

### System item

| Key | Required | Rule |
|---|---|---|
| `name` | yes | unique in the product (case-insensitive), 1–255 characters, never a topic, queue, table or bucket |
| `description` | no | one sentence: what it does, in the product's words (README first line, chart description) |
| `type` | yes | lowercase: `application`, `gateway`, `integration`, `database`, `cache`, `messaging`, `storage`, `other` |
| `platform` | yes | a platform name from `platforms.json`, `platforms-private.json`, or the existing platforms the user listed |
| `environments` | no | only when the system runs in **fewer** environments than its platform |
| `attributes` | no | `60-attributes-and-metadata`; `tool` names exactly as in Flowark |
| `metadata` | yes | at least `owner`, `kind`, `boundary`; see `60-attributes-and-metadata` |

Do not emit `dashboards`, `excludedTools` or anything else that is not listed above. The user adds them in Flowark.

### `resources-used.json`

One entry per application, per resource, per detail:

```json
[
  { "application": "order-api", "resource": "PostgreSQL orders-db", "detail": "table", "name": "sales.orders",
    "access": "read_write", "environments": ["dev", "prod"], "evidence": "crm-order-api:src/main/java/.../OrderEntity.java#@Table" },
  { "application": "order-api", "resource": "Kafka crm-msk", "detail": "topic", "name": "orders.v1",
    "access": "produce", "evidence": "crm-order-api:src/main/resources/application.yml#app.topics.orders" },
  { "application": "order-api", "resource": "Stripe API", "detail": "endpoint", "name": "POST /v1/payment_intents",
    "access": "call", "evidence": "crm-order-api:src/main/java/.../StripeClient.java#createIntent" },
  { "application": "crm-web", "resource": "order-api", "detail": "endpoint", "name": "GET /api/orders/{id}",
    "access": "call", "evidence": "crm-web:src/app/orders/order.service.ts#get" }
]
```

- `detail` is one of `table`, `schema`, `database`, `collection`, `topic`, `consumer_group`, `queue`, `exchange`,
  `subscription`, `stream`, `bucket`, `container`, `path`, `endpoint`, `rpc`, `cache_key`.
- `access` is one of `read`, `write`, `read_write`, `produce`, `consume`, `call`.
- `resource` and `application` are system names from `systems.json`.

## `discovery-report.md`

Use these sections, in this order:

1. **Summary.**
   - Repos scanned, skipped and failed.
   - Counts of platforms and systems, by type and boundary.
   - Open questions left.
2. **Systems.** One table row per system: name, type, kind, platform, environments, boundary, evidence (one or more
   `repo:path#key`) and confidence (`high`, `medium`, `low`).
3. **Platforms.** The same, plus "matched an existing Flowark platform" when it did.
4. **Merges.** Which findings were merged into one system and why: the same endpoint, or the same deployable.
5. **Attributes to check against a sample log.** Every field you were not sure about, with your guess.
6. **Platforms of type `other`.** Each one with its `metadata.technology` and why no type fits.
7. **Excluded.** Libraries, test-only dependencies and infrastructure, each with a one-line reason.
8. **Open questions.** Numbered, with your suggested answer.

## Never in any output

- Passwords, tokens, API keys, client secrets, private keys, certificates, SAS tokens, or connection strings with
  credentials. When a URL embeds `user:password@`, drop that part.
- The contents of `.env` files, Kubernetes `Secret` data, or `local.settings.json` values.
- Personal data, beyond a team name or a team mailbox as the owner.

## Uploading into Flowark

Tell the user exactly this, filling in the names:

1. **Check the names exist.** The environments and tools named in the files must already exist in Flowark
   (Organizations → Environments / Tools), and the product must use them (product Settings).
2. **Shared platforms.** Go to Organizations → your organization → Platforms → **Upload JSON**. Paste
   `platforms.json`, then **Validate**, then **Dry run**, then **Apply** in **merge** mode. Then, on the product's
   Platforms page, choose **Use an organization platform** for each one.
3. **Private platforms**, if any. On the product's Platforms page → Add: **Upload JSON**, using
   `platforms-private.json`. Validate, dry run and apply as above.
4. **Systems.** On the product's Systems page → Add: **Upload JSON**, using `systems.json`. Validate, dry run,
   apply in merge mode.
5. **Fix the rest.** Open **Attributes & Tools**, paste a sample log line for a few systems, and fix the fields
   listed in the report's "Attributes to check".

The same can be done through the API:
- `PUT /api/v1/organizations/{organizationId}/platforms/definitions`
- `PUT /api/v1/products/{productId}/platforms/definitions`
- `PUT /api/v1/products/{productId}/systems/definitions`

Each takes the body `{"content": "<file contents as a string>", "mode": "merge", "dryRun": true}`. Run it once with
`dryRun: true`, then again with `false`.

**Merge** only adds and updates. Never suggest **sync** mode on a first onboarding: sync deletes what is not in the
file.
