# Output contract

| File | Content | Uploaded? |
|---|---|---|
| `workflows.json` | every workflow, in the Flowark item format | yes |
| `entry-registry.json` | every entry point with its class, callers and the workflows it is inlined in | no; keeps the next run consistent |
| `discovery-report.md` | evidence, decisions, open questions | no |

## `workflows.json`

- **Strict JSON:** a JSON **array** of `workflow` items of the Flowark product definition schema (`flowark/v1`).
- **Names, never ids:**
  - systems by inventory name
  - no `id`, `systemIds`, `fromSystemId` or `entrySystemId`
- **Key order:** `name`, `description`, `tags`, `entryPoint`, `systems`, `connections`, `metadata`. Inside a
  connection: `from`, `to`, `protocol`, `mode`, `label`, `request`, `response`, `correlationMapping`, `logHints`,
  `environments`.
- **Leave out empty optional keys.** Do not output `dashboards` or `attributes`; the team adds them in Flowark.

```json
{
  "name": "Create Order",
  "description": "Places an order, checks the customer and books it for shipping.",
  "tags": ["orders", "complex", "public"],
  "entryPoint": { "system": "shop-gateway", "type": "http", "method": "POST", "endpoint": "/api/orders" },
  "systems": ["shop-gateway", "order-api", "Customer API (Customer 360)", "PostgreSQL orders-db", "Kafka ord-msk", "shipping-worker"],
  "connections": [
    { "from": "shop-gateway", "to": "order-api", "protocol": "http", "mode": "sync", "label": "POST /orders",
      "request": { "identifierField": "X-Correlation-ID" } },
    { "from": "order-api", "to": "PostgreSQL orders-db", "protocol": "database_write", "mode": "sync", "label": "sales.orders" }
  ],
  "metadata": { "owner": "@acme/orders-team", "calledFrom": ["shop-web"], "entryId": "shop-gateway http POST /api/orders" }
}
```

| Rule | |
|---|---|
| `entryPoint.system` | listed in `systems` |
| `entryPoint.type` | always written |
| `entryPoint.method` | only for `http`, and required there |
| `systems` | every system named in `entryPoint` and `connections`, each one exactly once, in flow order |
| `connections` | both ends in `systems`. One connection per distinct (from, to, protocol, label); the same pair may have several connections with different labels |
| protocol matches the target | `database_*` targets a `database` system, `cache_*` a `cache` system, messaging protocols a `messaging` system, `object_storage_*` and `file_*` a `storage` system |
| `environments` | only when narrower than "everywhere" |

## `entry-registry.json`

The registry rows of `70-naming-and-grouping`, one per entry point, including `skip` rows and their reason.

## `discovery-report.md`

1. **Summary:**
   - repos scanned
   - entry points found, per class (edge, inlined, orphan, skip)
   - workflows emitted, simple and complex
2. **Workflows:** per workflow, the evidence chain (entry handler, then each boundary call, as `repo:path#symbol`)
   and any conditions.
3. **Inlined entries:** each entry and the workflows it appears in.
4. **Skipped entries:** with the reason and the user's decision.
5. **Missing from the inventory:** calls to hosts or resources that are not systems yet, with evidence. Add them
   with systems discovery before uploading.
6. **Open questions:** numbered, with your suggested answer.

## Uploading into Flowark

Tell the user exactly this:

1. **Check the systems.** Every system named in `workflows.json` must already exist in the product: run systems
   discovery first and upload its output. **Never** tick "create missing systems" for these files. A missing
   system means the inventory is incomplete.
2. **Upload.** Go to Workflows → Add: **Upload JSON**, paste `workflows.json`, then **Validate** and read the plan.
   Expect only creates on a first run. Then **Dry run**, then **Apply** in **merge** mode. Never use sync on a first
   onboarding.
3. **Check a few.** Open two or three workflows: Topology, then Investigate with a real identifier, to check the
   systems and the identifier fields.

Through the API: `PUT /api/v1/products/{productId}/workflows/definitions` with
`{"content": "<file contents>", "mode": "merge", "dryRun": true}`, then again with `dryRun: false`.
