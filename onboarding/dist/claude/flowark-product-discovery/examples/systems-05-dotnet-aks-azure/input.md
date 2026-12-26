# Example 05: ASP.NET Core service on AKS with Azure Service Bus, Cosmos DB, Redis and a tax API

## Setup answers

- Product **Billing**, GitHub organization `acme`. Scope: `catalog-info.yaml` with `spec.system: billing`.
- Flowark environments `dev`, `prod`. The repos spell them `Development` and `Production`.
- Flowark tools: `Splunk` (logging, Splunk OTel Collector) and `Dynatrace` (apm)
- Existing Flowark platforms: `Azure AKS westeurope`
- New Azure managed services get one platform per service and region; each SaaS vendor gets its own platform.

## Repo `acme/bil-invoice-service` (class `app`)

`catalog-info.yaml`: `metadata.name: invoice-service`, `spec.owner: group:billing-team`, `spec.system: billing`

`src/InvoiceService/InvoiceService.csproj`: `Sdk="Microsoft.NET.Sdk.Web"`, `<TargetFramework>net8.0</TargetFramework>`,
`<Version>3.1.0</Version>`. Packages: `Azure.Messaging.ServiceBus`, `Microsoft.Azure.Cosmos`,
`StackExchange.Redis`, `Serilog.AspNetCore`.

`appsettings.json`
```json
{ "ServiceBus": { "Queue": "invoice-requests", "Topic": "invoice-issued" },
  "Cosmos": { "Database": "billing", "Container": "invoices" },
  "TaxApi": { "BaseUrl": "https://api.taxcalc.example.com/v2" },
  "Serilog": { "Enrich": [ "FromLogContext", "WithCorrelationId" ] } }
```

`appsettings.Development.json`
```json
{ "ConnectionStrings": {
    "ServiceBus": "Endpoint=sb://bil-sb-dev.servicebus.windows.net/;SharedAccessKeyName=app;SharedAccessKey=REDACTED",
    "Cosmos": "AccountEndpoint=https://bil-cosmos-dev.documents.azure.com:443/;AccountKey=REDACTED",
    "Redis": "bil-cache-dev.redis.cache.windows.net:6380,password=REDACTED,ssl=True" } }
```

`appsettings.Production.json` has the same keys, with hosts `bil-sb-prod`, `bil-cosmos-prod` and `bil-cache-prod`.

`src/InvoiceService/Program.cs`: `builder.Services.AddHttpClient<TaxClient>(c => c.BaseAddress = new Uri(config["TaxApi:BaseUrl"]))`.
`TaxClient` calls `GET /rates?country=...`. Redis keys are prefixed `invoice:`.

`deploy/helm/values-Development.yaml` and `values-Production.yaml`: `namespace: billing-dev` / `billing-prod`,
`env.ASPNETCORE_ENVIRONMENT`, `podAnnotations.splunk.com/index: billing`, `nameOverride: invoice-service`.

`azure-pipelines.yml`: `az aks get-credentials -n acme-aks-weu -g rg-platform-weu`, then `helm upgrade --install invoice-service`.

## Questions asked and answers

1. Is `api.taxcalc.example.com` another Acme product or a vendor? A vendor, TaxCalc Inc.
2. Dynatrace service ids are not in the repo. Should they be left for later? Yes.
