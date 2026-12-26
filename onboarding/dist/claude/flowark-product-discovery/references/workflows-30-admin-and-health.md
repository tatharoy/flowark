# Admin, health and technical endpoints

Every real flow becomes a workflow, **simple ones included**. A GET that only reads one table is a workflow,
tagged `simple`.

Technical and administrative entry points are not flows an engineer investigates. Propose them for skipping, and
**let the user decide**.

## Skip candidates

| Signal | Examples | Reason shown to the user |
|---|---|---|
| Health and readiness | `/health`, `/healthz`, `/ready`, `/live`, `/ping`, `/status`; Spring `/actuator/**`; ASP.NET `MapHealthChecks`; gRPC `grpc.health.v1.Health` | health check |
| Metrics, docs, info | `/metrics`, `/prometheus`, `/swagger-ui/**`, `/v3/api-docs`, `/openapi.json`, `/info`, `/version`, `/favicon.ico` | monitoring or docs |
| Admin and ops APIs | paths or controllers named `admin`, `ops`, `internal/ops`, `management`, `maintenance`, `debug`; feature flags (`/flags`, `/toggles`), cache evict or refresh (`/cache/clear`, `/cache/evict`), log level changes, "reprocess", "replay", "resync" endpoints used by support, broker or connector status (`/kafka/status`, `/consumers/pause`) | admin or operations API |
| Security-restricted technical APIs | `@PreAuthorize("hasRole('ADMIN')")`, `[Authorize(Roles = "Admin")]`, `@RolesAllowed("ops")`, routes behind an admin ingress | admin-only |
| Test and stub entries | controllers under `test`/`stub`/`mock` profiles, `@Profile("local")`, endpoints present only in `dev` | test or local only |
| Framework internals | Spring Boot error controller `/error`, login/logout handled by the framework, static resources | framework internal |

These are **not** skip candidates on their own: a GET by id, a search or list endpoint, a "status" of a business
object (`GET /orders/{id}/status`), a scheduled business job, or an endpoint called only by other systems. Those
are real flows.

## The question

Ask once, after indexing every repo, with the full list:

```
These look like health, admin or technical entry points. Skip them? [skip all]
| # | System       | Entry                          | Why                         |
| 1 | order-api    | GET /actuator/health           | health check                |
| 2 | order-api    | POST /admin/flags/{flag}       | admin API (feature flag)    |
| 3 | payment-api  | GET /internal/kafka-status     | operations API (broker)     |
| 4 | payment-api  | POST /admin/payments/{id}/replay | admin API (support replay) |
Reply "skip all", "keep 4", or "keep 2,4".
```

Kept entries are traced like any other. Skipped entries get class `skip` in the registry. They are listed in the
report with their reason, and they never appear in `workflows.json`.
