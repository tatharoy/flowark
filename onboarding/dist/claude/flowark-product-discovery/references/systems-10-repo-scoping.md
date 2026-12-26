# Repo scoping: which repositories are the product

The product boundary is a **list of repositories the user confirms**. Everything built from them is internal;
everything they call that is not built from them is external (`systems-50-boundary-and-naming`).

## Ways to find the repos

Offer these options and let the user pick one, or combine several:

| Strategy | How you apply it | Example answer |
|---|---|---|
| Name prefix or pattern | search the org's repos by name | "all repos starting with `crm-`" |
| Application or APM id in a file | `search_code` for the key and value | "`apmId: APM0012345` in `catalog-info.yaml` or `app.properties`" |
| Owner team or e-mail | search `CODEOWNERS`, `catalog-info.yaml` (Backstage), `OWNERS`, `pom.xml` `<developers>`, `package.json` `author` | "`@acme/crm-team`" or "`crm-dev@acme.com`" |
| GitHub topic or team | repos with the topic, or repos the GitHub team has access to | "topic `product-crm`" |
| Spreadsheet the team keeps | the user uploads an Excel or CSV file, or pastes the table | columns such as Repo, Team, App id, Notes |
| Explicit list | the user pastes repo names or URLs | — |

### Spreadsheet input

- Accept `.xlsx` and `.csv` uploads when you can read files. Otherwise ask the user to paste the table. Copying cells
  from Excel pastes as tab-separated text, which is fine.
- Find the repo column: a URL, `org/name` or a bare name. Bare names belong to the organisation from Setup.
- Keep the other columns: team becomes the default `owner`; app id goes to `metadata.appId`; notes are hints.
- Open each listed repo through the repository tools to check that it exists and that you can read it. Report
  repos that are missing, archived or not readable.
- Ask whether repos that match the same pattern but are **not** in the sheet should be added.

## Classify every candidate

Show the candidates as a table with a class and the reason, then ask for confirmation:

| Class | Signals | Scanned for systems? |
|---|---|---|
| `app` | a runnable entry point and a deploy artifact: Dockerfile, Helm chart, `serverless.yml`, `.ear`/`.war` packaging, Procfile, `mule-artifact.json` | yes |
| `ui` | a front-end build (`angular.json`, `vite.config.*`, `next.config.*`, React or Vue in `package.json`) | yes |
| `monorepo` | several apps (`apps/*`, `services/*`, Gradle or Maven multi-module projects that each have a Dockerfile or chart) | yes, one unit per app |
| `infra` | Terraform, Pulumi, CloudFormation, Bicep or ARM templates, Ansible | yes, for platforms and managed resources only |
| `gitops` | Helm umbrella charts, Kustomize overlays, ArgoCD or Flux manifests for other repos' apps | yes, for platforms, environments and attributes |
| `library` | published as a package (Maven `jar` with no main class, npm package without a server, a Python package), `*-common`, `*-sdk` | no (record it in the report) |
| `docs`, `tooling`, `test` | docs sites, scripts, load or e2e test suites | no |
| `archived` | archived or no commits for a long time (say so; do not judge) | ask |

Example confirmation message:

```
I found 23 repos for the rule "name starts with crm-":
| # | Repo              | Class   | Why                                      |
| 1 | crm-order-api     | app     | Dockerfile, chart/Chart.yaml             |
| 2 | crm-web           | ui      | angular.json, nginx Dockerfile           |
| 3 | crm-common        | library | jar, no main class                       |
| 4 | crm-platform-tf   | infra   | terraform/*.tf (aws_db_instance, aws_msk_cluster) |
...
Questions:
1. Are 1–23 all part of the product? [yes]
2. crm-legacy-batch is archived. Scan it? [no]
3. crm-shared-auth is owned by @acme/identity in CODEOWNERS. Ours, or another product's? [another product → external]
```

## Rules

- **Never scan a repo the user did not confirm**, even if an app calls it. Calling it makes it an external system.
- A repo owned by another team but **deployed as part of this product** (for example a vendored fork) is internal
  only if the user says so.
- For ops repos shared by several products (one Terraform repo for the whole company), read **only the resources
  the product's apps reference** (matching hosts, names or tags) and ignore the rest.
- Work in batches of about 10 repos, ordered `infra` and `gitops` first (they name the platforms and hosts), then
  `app`, `monorepo` and `ui`.
