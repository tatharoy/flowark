# Entry registry, grouping and naming

## The entry registry: one workflow per entry point, never two

A call that is already part of one workflow must not become a second workflow when its own repo is scanned.

Example: repo ABC's `POST /orders` calls repo DEF's `POST /payments`.
- **ABC's workflow:** "Create Order" includes the DEF hop and everything DEF does for it (its database writes, its
  Kafka publish...).
- **Scanning DEF:** creates **no** workflow for `POST /payments` on account of that call.
- **Repo XYZ** also calls DEF's `POST /payments` from its own `POST /refunds`. That call is part of XYZ's workflow
  "Create Refund". The DEF hop is inlined there too: a different flow, so not a duplicate.
- **DEF's `POST /payments` gets a workflow of its own only when** it is also reachable from outside the product,
  or nobody calls it.

**Resources are different.** A table, topic or bucket appears in every workflow that touches it. If "Create Order"
and "Create Refund" both write table `payments`, both workflows show that call. The duplicate rule applies only to
**entry points**.

### Building the registry

During indexing (Phase 2), add one row per entry point of **every** confirmed repo:

```json
{ "id": "payment-api http POST /payments", "system": "payment-api", "type": "http", "method": "POST",
  "endpoint": "/payments", "reachableFromOutside": false,
  "callers": ["order-api http POST /orders (ord-order-api:.../PaymentClient.java#charge)",
              "refund-api http POST /refunds (ord-refund-api:.../PaymentsGateway.java#pay)"],
  "class": "inlined", "inlinedIn": ["Create Order", "Create Refund"],
  "evidence": "ord-payment-api:src/main/java/.../PaymentController.java#create" }
```

The id is `<system> <type> [<METHOD>] <endpoint>`, for example `payment-api http POST /payments`,
`shipping-worker message orders.created`, `settlement-job schedule 0 2 * * *`. The method is there only for http.
The workflow's `metadata.entryId` repeats it.

**`reachableFromOutside`** is true when any of these holds:
- an ingress host or public route points at the system's path
- a gateway route (Kong, Spring Cloud Gateway, APIM, API Gateway) forwards to it
- a UI repo calls it
- the API spec is published as public
- the entry is a `schedule`, `event`, `file`, `database_trigger` or `manual` entry
- it consumes a topic or queue that something **outside** the product produces

**`callers`** are the boundary calls in other product repos that target this entry: HTTP, gRPC and SOAP clients
resolved to this system and path, and producers of the topic or queue it consumes.

### Classes

| `class` | When | Output |
|---|---|---|
| `edge` | `reachableFromOutside` is true | its own workflow. If product systems also call it, it is **also** inlined in their workflows; those are different flows. |
| `inlined` | not reachable from outside, and at least one product caller | no workflow of its own; it appears inside each caller's workflow (`inlinedIn`) |
| `orphan` | not reachable from outside and no caller found in the scanned repos | its own workflow with `metadata.needsReview: true`; a caller may live in a repo outside the scope |
| `skip` | confirmed health, admin or technical entry (`workflows-30-admin-and-health`) | nothing; listed in the report |

**Classify only after all repos are indexed.** A later batch may reveal a caller, which turns an `orphan` into
`inlined`. Emit workflows once, at the end, never batch by batch.

**Duplicates are checked by entry id only.** Two workflows with the same downstream chain under different entries
are not duplicates. Two workflows with the same entry id always are, so keep one.

### When the gateway is the entry

The public entry is the gateway route, for example `shop-gateway http POST /api/orders`. The backend endpoint it
forwards to, `order-api http POST /orders`, is then `inlined` in that workflow. The workflow's entry point is the gateway
route, and the first connection is gateway → service.

### UIs

A UI (`kind: ui`) is not a workflow system. The flow starts at the first backend entry the UI calls, whether that
is the gateway or the service. List the UIs that call the entry in `metadata.calledFrom`, for example
`["shop-web"]`.

## Names, descriptions and tags

- **Name** (unique in the product), by naming style:
  - **business:** the OpenAPI `summary`, else `operationId` split into words (`createOrder` → "Create Order"), else
    the handler method name, else the job or listener name ("Nightly Settlement Report", "Ship Order")
  - **entry:** `POST /orders`, `message orders.created`, `schedule 0 2 * * *`

  On a clash, add the system: "Get Status (order-api)".
- **Description:** one sentence on what the flow does for the business, from the spec `description`, Javadoc or
  README. Then the entry in brackets when the name does not show it.
- **Tags:**
  - `simple` when the flow has at most one boundary call and only reads; otherwise `complex`
  - the entry type when it is not `http`: `message`, `schedule`...
  - the main resource or domain noun: `orders`, `payments`
  - `public` when the entry is exposed outside the company
- **`favorite`:** never set it. The team chooses.
- **`metadata`:**
  - `owner`: the owner of the entry system
  - `calledFrom`: the UIs
  - `scheduler`: Control-M, Airflow... for schedules
  - `entryId`: the registry id
  - `needsReview`: `true` for orphans and unresolved calls
  - `conditions`: short notes on conditional calls
