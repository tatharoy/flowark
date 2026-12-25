# Example 03: health and admin endpoints are proposed for skipping

`ord-order-api` also has:
- Spring Boot Actuator (`management.endpoints.web.exposure.include: health,info,prometheus`).
- `AdminController` (`@PreAuthorize("hasRole('ADMIN')")`):
  - `POST /admin/flags/{flag}` toggles a feature flag in `PostgreSQL orders-db`
  - `POST /admin/orders/{id}/replay` re-publishes `orders.created` for one order
- `OpsController`: `GET /internal/kafka-status` returns consumer lag.
- `OrderController`: `GET /orders/{id}/status` reads `sales.orders.status`, through the gateway.

## Question asked

```
These look like health, admin or technical entry points. Skip them? [skip all]
| # | System    | Entry                              | Why                           |
| 1 | order-api | GET /actuator/health, /info, /prometheus | health and monitoring    |
| 2 | order-api | POST /admin/flags/{flag}           | admin API (feature flag)      |
| 3 | order-api | GET /internal/kafka-status         | operations API (broker)       |
| 4 | order-api | POST /admin/orders/{id}/replay     | admin API (support replay)    |
```
Answer: **"keep 4"**. Support uses the replay during incidents. The admin ingress `orders-admin.acme.internal`
exposes `/admin/**`.
