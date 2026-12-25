# Why this output

- **Scoping (10).** The product is found by `catalog-info.yaml` `spec.system: billing`, a Backstage catalog file.
  The owner comes from `spec.owner`, with the `group:` prefix dropped.
- **Stack (20).** `Microsoft.NET.Sdk.Web` on `net8.0` makes it ASP.NET Core 8. The name is the catalog name, which
  also equals the Helm `nameOverride`.
- **Environments.** `Development` maps to `dev` and `Production` maps to `prod`, as agreed in Setup.
- **Secrets (00, 70).** The connection strings contain `SharedAccessKey`, `AccountKey` and `password`. Only the host
  part is kept in `endpoints`. Nothing else from the connection strings is copied.
- **One system per physical resource (50).**
  - One Service Bus **namespace** is one system: the queue and the topic are workflow details.
  - The Cosmos account and the Redis cache are one system each, with the `-dev`/`-prod` hosts merged.
- **Boundary (50).** The user said TaxCalc is a vendor, so it is an `external_api` system on its own `saas`
  platform. No more specific SaaS type fits a tax API, so the platform type is `external_api`.
- **Platform types (30).** Service Bus is `message_queue`, Cosmos DB is `document_database` and Azure Cache for
  Redis is `cache`. Each has one platform per region, and the AKS cluster already exists.
- **Attributes (60).**
  - The index annotation is the same in both environments, so the field is unscoped. It is set on the system, not on
    the shared AKS platform.
  - Serilog's `WithCorrelationId` enricher writes `CorrelationId`, which becomes the `identifierField`.
  - There is no Dynatrace entry, because `dt.entity.service` is an id that only Dynatrace knows. The report lists it
    under "Attributes to check".
