# What is not a system

Do not create systems for the items below unless the user opts them back in during Setup. Mention each excluded item
you met in the report's "Excluded" section, so the user can change their mind.

| Not a system | Why | Where it goes instead |
|---|---|---|
| Libraries, SDKs, shared modules (`*-common`, `*-commons`, `*-sdk`, `*-starter`) | not deployed on their own | report: "Libraries" |
| Test-only dependencies: H2, HSQLDB, Testcontainers, WireMock, LocalStack, embedded Kafka, `docker-compose` used for local runs, `application-test.yml`, `application-local.yml` | not in any environment | nothing |
| Build and delivery: CI/CD servers, artifact repositories (Nexus, Artifactory, ECR, ACR), Sonar, container registries | not on the request path | nothing |
| Observability back-ends and agents: Splunk HEC, Datadog agent, OTel collector, Fluent Bit, CloudWatch, Application Insights, Prometheus, Grafana | these are Flowark **tools**, not systems | tool hints in the report |
| Secret and key stores: Vault, AWS Secrets Manager, Parameter Store, Azure Key Vault, GCP Secret Manager, KMS | infrastructure, read at start-up | nothing |
| Identity infrastructure: IAM, Entra ID / Azure AD app registrations, service accounts | infrastructure | nothing. **But** a product's own identity provider called at run time (Keycloak, Okta, Auth0, an internal IAM API) **is** a system, usually external. |
| Service discovery and config: Eureka, Consul, Spring Cloud Config Server, Kubernetes DNS | infrastructure | nothing; a Config Server the product deploys from its own repo is an app only if the user wants it |
| Networking: load balancers, ingress controllers, service meshes, CDNs, DNS, WAFs | infrastructure | UI metadata (`cdn`) or nothing |
| Feature-flag services (LaunchDarkly, Unleash) | read-mostly configuration | report only; opt-in |
| Schedulers that only trigger (Control-M, Autosys, cron) | not systems themselves | the triggered job is a `batch` system; the scheduler goes in its metadata (`scheduler`) |
| A topic, queue, table, schema, bucket, container, export path or URL path | a workflow detail | `resources-used.json` |
| A database or broker reached through another product's API | belongs to the other product | nothing beyond the external API system |

Ask when an item does not fit this table. Examples: a "notifications" SaaS for e-mail or SMS, a payment gateway
reached through a proxy, a mainframe reached through MQ.
