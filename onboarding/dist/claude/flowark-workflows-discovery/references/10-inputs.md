# Inputs: the systems inventory

Workflows only connect systems that Flowark already knows. Load these first.

| Input | From | Used for |
|---|---|---|
| `flowark-context.json` | Flowark → Download context (the product's configuration export) | everything below at once: `systems` is the inventory, `environments` the names; its `workflows` are the ones that already exist |
| `systems.json` | systems discovery output, or Flowark Systems → Download JSON | the exact system names; `metadata.kind` (`service`, `ui`, `worker`, `gateway`...); `metadata.endpoints` (hosts per environment); `metadata.repository` (which repo builds which system); `boundary` |
| `resources-used.json` | systems discovery output | a head start: which application reads or writes which table, produces or consumes which topic, and calls which path, with evidence. Confirm each entry in the code; never copy one without finding the call. |
| the systems checkpoint | systems discovery | the confirmed repos, environment mapping and answers, so nothing is asked twice |
| Flowark environments | the inventory or the user | `connections[].environments`, when a call happens only in some environments |

## Resolving a call to a system

The code names a host, a Service, a client, a topic or a bucket. Find the system it belongs to:

1. **A host or base URL** (`https://payment-api.prd.acme.internal`, `http://payment-api:8080`, a Kubernetes
   Service name): match it against `metadata.endpoints`, ingress hosts and gateway routes in the inventory, and the
   Helm release or Service names of each repo.
2. **A JDBC URL, a broker set, an account and region:** match the physical endpoint against the database,
   messaging and storage systems. Systems discovery grouped resources by endpoint, so a table always belongs to
   the system of its host.
3. **A client library or SDK of another product** (`customer-client` jar, a generated OpenAPI client): match its
   base URL property against the external systems.
4. **No match:** do not invent a system. Record the call as **missing from the inventory**, with the host and
   evidence, in the report. At the end, tell the user to add these systems with systems discovery (or by hand)
   before uploading. A workflow that names a missing system is refused by Flowark.

## Environments

A call that exists only in some environments gets `environments`, for example:
- a feature flag that is on only in `prod`
- a stub used in `dev`
- a consumer deployed only in `prod`

Leave `environments` out when the call happens everywhere. Flowark already hides calls whose ends are not deployed
in an environment.
