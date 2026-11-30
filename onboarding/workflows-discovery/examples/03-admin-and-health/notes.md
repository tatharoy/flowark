# Why this output

- **Skip candidates (30).** The actuator endpoints, the feature-flag toggle and the Kafka status endpoint match the
  skip signals. The user confirmed skipping them, so they are `skip` rows in the registry and not workflows.
- **Kept by the user.** The replay is admin-only, but support uses it during incidents, so the user kept it. It is
  reachable through the admin ingress, which makes it `edge`. It is traced like any other entry, through the topic
  into `shipping-worker`. It is tagged `admin`.
- **A business status is not a health check.** `GET /orders/{id}/status` returns an order's status. It was never a
  skip candidate.
