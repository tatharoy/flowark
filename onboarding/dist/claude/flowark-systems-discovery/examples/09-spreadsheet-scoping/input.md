# Example 09: scoping from the team's spreadsheet, and OpenShift on-prem

## Setup answers

- Product **Claims**, GitHub organization `acme-insurance`
- Flowark environments `test`, `prod`. The repos spell them `sit` and `prd`.
- Flowark tools: `Splunk` (logging)
- Field conventions: OpenShift logs are forwarded with `kubernetes.namespace_name` and `kubernetes.container_name`.
- Existing Flowark platforms: none

## Scoping: the user pasted from Excel (tab-separated)

```
Repository	Team	App ID	Notes
clm-claims-api	Claims Core	APM-20417	main API
clm-claims-ui	Claims Core	APM-20418
clm-fnol-intake	Claims Intake	APM-20433	moved to new org?
clm-legacy-batch	Claims Core	APM-11002	retired 2024
```

The assistant checked each repo through the GitHub MCP server, then answered:

```
| Repo             | Found | Class   | Note                                                  |
| clm-claims-api   | yes   | app     | Dockerfile, openshift/*.yaml                          |
| clm-claims-ui    | yes   | ui      | angular.json                                          |
| clm-fnol-intake  | no    | -       | not in acme-insurance; maybe moved. Which org or URL? |
| clm-legacy-batch | yes   | archived| archived 2024-03; skip?                               |
Also matching "clm-" but not in the sheet: clm-claims-perf-tests (test suite). Add it?
```

The user answered:
- `clm-fnol-intake` is out of scope for now.
- Skip the archived repo.
- Do not add the perf tests.

This example shows only `clm-claims-api`. The UI is scanned in the same batch and left out here for brevity.

## Repo `acme-insurance/clm-claims-api`

`build.gradle.kts`: Spring Boot `3.3.1`, `spring-boot-starter-web`, Oracle driver `ojdbc11`.
`settings.gradle.kts`: `rootProject.name = "claims-api"`.

`openshift/deployment.yaml`: `kind: Deployment`, `metadata.name: claims-api`, container `claims-api`.
`openshift/route.yaml`: `kind: Route`, `host: claims-api-clm-<env>.apps.ocp-dc2.acme-insurance.local`.

`Jenkinsfile` (excerpt)
```groovy
sh "oc login https://api.ocp-dc2.acme-insurance.local:6443 --token=${OC_TOKEN}"
sh "oc project clm-${ENV}"
sh "oc apply -f openshift/"
```

`src/main/resources/application-sit.yml`: `spring.datasource.url: jdbc:oracle:thin:@//clmdb-sit.dc2.acme-insurance.local:1521/CLMSVC`
`src/main/resources/application-prd.yml`: `spring.datasource.url: jdbc:oracle:thin:@//clmdb.dc2.acme-insurance.local:1521/CLMSVC`

`ClaimRepository`: table `CLAIMS.CLAIM`.
