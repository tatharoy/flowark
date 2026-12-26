# Why this output

- **Spreadsheet scoping (10).**
  - The pasted table is tab-separated. The repo column holds bare names, resolved against the organization
    `acme-insurance`.
  - Every row was checked through MCP before scanning. The missing repo, the archived repo and the unlisted
    `clm-` repo were each put to the user as a question, never silently included or dropped.
  - The `Team` column became `owner`. The `App ID` column became `metadata.appId`.
- **Platform type by kind (30).**
  - `oc login`, `oc project` and `kind: Route` mean OpenShift. OpenShift is Kubernetes, so the platform has
    `type: "kubernetes"` and `metadata.technology: "openshift"`, and it is `on-prem`.
  - The Oracle databases in DC2 get their own platform of type `relational_database`.
  - The cluster name comes from the API server host. The OC token is never copied.
- **Language.** `build.gradle.kts` with Kotlin sources under `src/main/kotlin` means the language is `kotlin`.
  The name comes from `rootProject.name` and matches the Deployment name.
- **Environments.** The `sit` profile maps to Flowark `test` and `prd` maps to `prod`.
  - The namespaces come from `oc project clm-${ENV}`.
  - The Route hosts are the app's own addresses, kept in `endpoints` for reference.
- **Attributes (60).** The user's confirmed OpenShift conventions are `kubernetes.container_name` and
  `kubernetes.namespace_name` (Fluentd-style), so those names are used rather than the Splunk OTel defaults.
- **Database (40, 50).** The Oracle hosts `clmdb-sit` and `clmdb` differ only by an environment token, so they are
  one system, named after the host: `Oracle CLMDB`.
