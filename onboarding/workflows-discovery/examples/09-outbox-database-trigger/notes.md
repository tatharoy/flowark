# Why this output

- **An outbox poller is a database trigger (20).** The `@Scheduled` only polls. What starts the work is a new row,
  so the type is `database_trigger` and the endpoint is the table. A Debezium connector on the same table would be
  described the same way.
- **A trigger is its own flow.** The relay has its own logs, so it is its own workflow. `order-api` writes the
  outbox row in its own workflow. The relay is not inlined there, because the database decouples the two.
