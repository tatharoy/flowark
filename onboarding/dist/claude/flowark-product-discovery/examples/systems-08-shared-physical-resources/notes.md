# Why this output

- **Same host, different schemas → one system (50).** `order-intake` uses schema `intake` and `shipping-worker`
  uses schema `shipping`, both in database `fulfilment` on the same Aurora cluster endpoint and port. That is one
  system, `PostgreSQL ful-pg`. The schemas and tables are workflow details in `resources-used.json`.
- **Same broker set, different topics → one system.**
  - The two apps list the brokers in a different order (`b-1,b-2` and `b-2,b-1`). Sorted, the sets are equal, so
    there is one `Kafka ful-msk`. The endpoint is written sorted.
  - The topics `fulfilment.orders.received` and `fulfilment.shipments.created` are not systems.
- **Different host → a different system.** `ful-reporting-pg` is another Aurora cluster, so it becomes
  `PostgreSQL ful-reporting-pg`, even though it is the same engine, product and owner.
- **Dev and prod → one system each.**
  - `ful-pg-dev.cluster-c1a2b3` and `ful-pg.cluster-d4e5f6` differ by the environment token `-dev` and the cluster id.
    Matching on `ful-pg` with the env token removed makes them one system with two `endpoints`.
  - The cluster ids alone do not prove it. The assistant asked: "Are `ful-pg-dev.cluster-c1a2b3...` and
    `ful-pg.cluster-d4e5f6...` the same database in dev and prod?" The user said yes.
- **Kinds (20).**
  - `shipping-worker` has no controllers and only consumes and produces, so it is kind `worker`.
  - The Spring Boot version is not in the excerpt, so the framework is plain `Spring Boot`.
- **Platforms.** All three platforms already exist in Flowark, so none are emitted.
