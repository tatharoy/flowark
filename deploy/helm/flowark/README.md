# Flowark Helm chart

Deploys Flowark 1.0.0 on Kubernetes:

| Workload | Image | Port | Notes |
|---|---|---|---|
| `<release>-api` | `flowark-api` | 8080 | Spring Boot API. **Exactly one replica**, strategy `Recreate`. |
| `<release>-web` | `flowark-web` | 8080 | nginx serving the React app; proxies `/api`, `/v3/api-docs` and `/swagger-ui` to the API. The only workload the ingress reaches. |
| `<release>-agent` | `flowark-agent` | 8090 | Optional AI agent service for Ask (`agent.enabled`). ClusterIP only, never exposed. linux/amd64 only. |

> **No sign-in yet.** Flowark 1.0.0 has no authentication. Never expose it directly: put it behind your SSO
> (for example oauth2-proxy with ingress-nginx `auth-url`, ALB OIDC/Cognito authentication, or your identity-aware proxy)
> or keep it on an internal network.

## Build and push the images

From the repository root (replace the registry and tag):

```bash
REGISTRY=myregistry.azurecr.io     # or <account>.dkr.ecr.<region>.amazonaws.com
TAG=1.0.0

# API: built from the repository root (it needs the model, linking and dialects modules, docs/schema and onboarding/)
docker build -f apps/flowark-api-service/Dockerfile -t $REGISTRY/flowark-api:$TAG .

# Web: built from its own folder
docker build -t $REGISTRY/flowark-web:$TAG apps/flowark-web

# Agent: built from the repository root, linux/amd64 only (the bundled dtctl, pup and splunkctl binaries are amd64)
docker build --platform linux/amd64 -f apps/flowark-agent/Dockerfile -t $REGISTRY/flowark-agent:$TAG .

docker push $REGISTRY/flowark-api:$TAG
docker push $REGISTRY/flowark-web:$TAG
docker push $REGISTRY/flowark-agent:$TAG
```

Log in first with `az acr login -n <acr>` (ACR) or
`aws ecr get-login-password | docker login --username AWS --password-stdin <account>.dkr.ecr.<region>.amazonaws.com` (ECR).
Base images can be swapped for your own patched mirrors with `--build-arg` (`JAVA_BUILD_IMAGE`, `JAVA_RUNTIME_IMAGE`,
`NODE_BUILD_IMAGE`, `NGINX_RUNTIME_IMAGE`); see "Base images" in the repository's `CLAUDE.md`.

## Install

```bash
kubectl create namespace flowark

# Production databases: the password in a Secret (the chart never takes a password as a value)
kubectl -n flowark create secret generic flowark-db --from-literal=password='<password>'

# Optional: the agent's credentials (any key may be missing; that tool is then reported as not readable)
kubectl -n flowark create secret generic flowark-agent-secrets \
  --from-literal=ANTHROPIC_API_KEY='<key>' \
  --from-literal=FLOWARK_DT_READ_TOKEN='<read-only token>'

helm upgrade --install flowark deploy/helm/flowark -n flowark -f my-values.yaml
```

Example values:

| File | For |
|---|---|
| `values-minikube.yaml` | minikube: SQLite with demo data, ingress-nginx on `flowark.local` (or port-forward), locally built images (`pullPolicy: Never`), agent with credentials as env vars. |
| `values-aks.yaml` | AKS: Azure Database for PostgreSQL, app routing add-on (`webapprouting.kubernetes.azure.com`), Azure Key Vault through the Secrets Store CSI driver with workload identity, ACR images. |
| `values-eks.yaml` | EKS: RDS for PostgreSQL, AWS Load Balancer Controller (`alb`), AWS Secrets Manager through the CSI driver (ASCP) with IRSA, ECR images. |

Without an ingress, reach the app with `kubectl -n flowark port-forward svc/flowark-web 5173:8080` and open
http://localhost:5173 (the default CORS origin).

## Upgrade

```bash
helm upgrade flowark deploy/helm/flowark -n flowark -f my-values.yaml --set image.tag=1.0.1
```

The API is replaced, not rolled (one replica, `Recreate`): expect a short outage while Flyway migrates the database.
Back up the database first. The generated `FLOWARK_SECURITY_SECRET` (Secret `<release>-security`) is reused on every
upgrade and kept on uninstall (`helm.sh/resource-policy: keep`), as is the SQLite PVC; back the key up, because stored
secrets cannot be decrypted without it.

Uninstall with `helm uninstall flowark -n flowark`; delete the kept Secret and PVC by hand if you really want them gone.

## Rules worth knowing

- **One API replica.** There is deliberately no `api.replicas`: SQLite allows one writer, the demo seeder and the agent's
  run tokens assume one instance. The agent also runs as one replica (a run and its clarifying questions live in its
  memory). `web` is stateless and can scale (`web.replicaCount`).
- **SQLite is for trials.** It lives on a ReadWriteOnce PVC at `/data`. Move to PostgreSQL, MySQL/MariaDB or Oracle with
  the **Data export** page (it writes a SQL script for the target database); the new Flowark must run in UTC.
- **Demo data is off** (`api.seed: false`). Turn it on only for trials.
- **Read-only credentials only.** Every vendor credential given to the agent must be read-only.
- **Long-lived Ask streams.** Ask uses server-sent events that may stay silent for up to 120 s while waiting for the user.
  Raise the ingress/load-balancer idle timeout above that and turn buffering off (see `ingress.annotations`).

## What the agent needs to reach (egress)

- The model endpoint: `api.anthropic.com:443` (route `direct`), or your LLM gateway (`agent.llm.route: gateway`,
  `agent.llm.gateway.url`).
- The vendor APIs you configure, read-only:
  Dynatrace `https://<id>.apps.dynatrace.com` (443), Datadog `https://api.<site>` (443),
  Splunk management `https://<search-head>:8089` (add 8089 to `networkPolicy.agentExtraEgressPorts`).
- The Flowark API, inside the cluster (`http://<release>-api:8080`), for the Flowark tools.
- DNS.

With `networkPolicy.enabled`, the agent may only reach DNS, the API and port 443 (plus `agentExtraEgressPorts`) on
`networkPolicy.agentEgressTo` (default: any address). Restrict it further with an egress gateway or firewall if your
CNI cannot match on host names.

## Agent credentials

Flowark stores only *references* to credentials (`env:NAME` or `file:/path`), never the values. The chart builds the
references from `agent.secrets`:

- `mode: env` — each key of `agent.secrets.existingSecret` listed in `agent.secrets.keys` becomes an environment
  variable of the agent; connectors get `env:<KEY>`.
- `mode: file` — the credentials are files under `agent.secrets.mountPath` (`/var/run/flowark-secrets`), from the
  Secret as a volume, or from the Secrets Store CSI driver when `secretsStore.agent.enabled`; connectors get
  `file:/var/run/flowark-secrets/<KEY>`.

The **model key is always an environment variable** (the agent resolves only `env:` for it). In file mode with the CSI
driver, sync it into a Kubernetes Secret with `secretsStore.agent.secretObjects` and name that Secret in
`agent.secrets.existingSecret` (see the AKS and EKS examples). Without a model key the agent still starts and Ask
answers with links.

Each entry of `agent.connectors` becomes `FLOWARK_AGENT_CONNECTORS_<n>_*` on the API. `tool` must be the tool's name
in Flowark; `credential` names a key of `agent.secrets.keys` (or give `secretRef` yourself). The Datadog app key is
not a connector credential: the agent reads it through `agent.secrets.keys.datadogAppKey`.

## AKS notes

- Enable the add-ons: `azure-keyvault-secrets-provider`, workload identity (`--enable-oidc-issuer --enable-workload-identity`)
  and app routing (`--enable-app-routing`). Attach the ACR to the cluster so no pull secret is needed.
- One user-assigned managed identity with **Key Vault Secrets User**, federated with both service accounts
  (`<release>` for api/web and `<release>-agent`). Pods that use it carry `azure.workload.identity/use: "true"`.
- Azure Database for PostgreSQL flexible server: create the database and user first; TLS is negotiated by default
  (`jdbcUrl` with `sslmode=verify-full` to verify the certificate).
- The app routing add-on is ingress-nginx, so the `nginx.ingress.kubernetes.io/*` timeout and buffering annotations apply.

## EKS notes

- Install the AWS Load Balancer Controller, the Secrets Store CSI driver **with `syncSecret.enabled=true`** and the
  AWS provider (ASCP). Use IRSA (or EKS Pod Identity) roles that can read only their own secret.
- ALB: `target-type: ip` (the Services are ClusterIP), `idle_timeout.timeout_seconds=180` for Ask, ACM certificate. TLS
  ends at the ALB, so set `api.corsAllowedOrigins` to the https origin.
- RDS for PostgreSQL: create the database and user first; put the RDS subnets in `networkPolicy.databaseTo`.
- Network policies need the VPC CNI with network policy enforcement enabled (or Calico/Cilium).

## Values

| Key | Default | Meaning |
|---|---|---|
| `nameOverride` / `fullnameOverride` | `""` | Override the chart name / the resource name prefix. |
| `image.registry` | `""` | Registry prepended to every repository. |
| `image.tag` | `""` (appVersion) | Tag of all three images. |
| `image.pullPolicy` | `IfNotPresent` | Pull policy (`Never` for minikube with local images). |
| `imagePullSecrets` | `[]` | Pull secrets for a private registry. |
| `serviceAccount.create` / `.name` / `.annotations` | `true` / `""` / `{}` | Service account of api and web (workload identity / IRSA annotations). |
| `serviceAccount.automountServiceAccountToken` | `false` | Flowark never calls the Kubernetes API. |
| `podLabels` / `podAnnotations` | `{}` | Added to every pod. |
| `api.image.repository` / `.tag` | `flowark-api` / `""` | API image. |
| `api.seed` | `false` | Load the demo data on first start. |
| `api.securitySecret.existingSecret` | `""` | Secret with `FLOWARK_SECURITY_SECRET`; empty: the chart creates `<release>-security`. |
| `api.securitySecret.key` | `FLOWARK_SECURITY_SECRET` | Key in that Secret. |
| `api.securitySecret.value` | `""` | Value of the chart-created Secret; empty: random, generated once and reused on `helm upgrade`. Tools that render with `helm template` (Argo CD, for example) cannot reuse it and would generate a new key on every render, so stored secrets become unreadable: with those tools always set `api.securitySecret.existingSecret`. |
| `api.corsAllowedOrigins` | `[]` | CORS origins; empty: from `ingress.hosts` (https when in `ingress.tls`), else `http://localhost:5173`. |
| `api.dialects.files` | `{}` | Extra vendor dialect YAMLs (file name → content), mounted at `/dialects`. |
| `api.dialects.existingConfigMap` | `""` | Or an existing ConfigMap of dialect files. |
| `api.service.type` / `.port` | `ClusterIP` / `8080` | API Service. |
| `api.resources` | 250m / 768Mi, limit 1Gi | API resources (the JVM uses 75 % of the limit). |
| `api.podSecurityContext` / `api.securityContext` | uid 10001, read-only root | Security contexts; `/tmp` is an emptyDir. |
| `api.probes.*` | see values.yaml | Startup (5 min for migrations), liveness and readiness on the actuator groups. |
| `api.extraEnv` / `.extraVolumes` / `.extraVolumeMounts` | `[]` | Extra env and volumes. |
| `api.nodeSelector` / `.tolerations` / `.affinity` / `.podLabels` / `.podAnnotations` | empty | Scheduling and metadata. |
| `database.type` | `sqlite` | `sqlite`, `postgres`, `mysql` or `oracle`. |
| `database.sqlite.persistence.enabled` | `true` | SQLite on a PVC (`false`: emptyDir). |
| `database.sqlite.persistence.existingClaim` / `.storageClass` / `.size` / `.accessModes` | `""` / `""` / `1Gi` / `[ReadWriteOnce]` | The PVC. |
| `database.host` / `.port` | `""` / `""` | Database host; port defaults to 5432 / 3306 / 1521. |
| `database.name` | `flowark` | Database (postgres, mysql) or service name (oracle). |
| `database.user` | `flowark` | Database user. |
| `database.jdbcUrl` | `""` | Full JDBC URL instead of host/port/name (`SPRING_DATASOURCE_URL`). |
| `database.existingSecret` / `.passwordKey` | `""` / `password` | Secret and key of the password (required for non-SQLite). |
| `web.image.repository` / `.tag` | `flowark-web` / `""` | Web image. |
| `web.replicaCount` | `1` | Web replicas. |
| `web.service.type` / `.port` | `ClusterIP` / `8080` | Web Service. |
| `web.resources` / security contexts / scheduling | see values.yaml | uid 101, read-only root with `/tmp` and `/etc/nginx/conf.d` as emptyDirs. |
| `ingress.enabled` | `false` | Create an Ingress to web. |
| `ingress.className` | `""` | Ingress class. |
| `ingress.annotations` | `{}` | Annotations (see the commented SSE timeouts). |
| `ingress.hosts` | `flowark.example.com`, `/` | Hosts and paths. |
| `ingress.tls` | `[]` | TLS entries. |
| `agent.enabled` | `false` | Deploy the agent service and wire the API to it. |
| `agent.image.repository` / `.tag` | `flowark-agent` / `""` | Agent image (linux/amd64). |
| `agent.nodeSelector` | `kubernetes.io/arch: amd64` | Keep the agent on amd64 nodes. |
| `agent.service.port` | `8090` | ClusterIP Service port. |
| `agent.serviceAccount.*` | create, no annotations | Separate service account for the agent (workload identity / IRSA). |
| `agent.secrets.mode` | `env` | `env` or `file` credentials (see above). |
| `agent.secrets.existingSecret` | `""` | Secret with the credentials (env mode) / with the model key (file mode with CSI). |
| `agent.secrets.mountPath` | `/var/run/flowark-secrets` | Where credential files are mounted. |
| `agent.secrets.keys.*` | `ANTHROPIC_API_KEY`, `FLOWARK_DT_READ_TOKEN`, `FLOWARK_DD_API_KEY`, `FLOWARK_DD_APP_KEY`, `FLOWARK_SPLUNK_TOKEN` | Secret key / file name of each credential. |
| `agent.llm.route` / `.provider` | `direct` / `anthropic` | Direct to the provider or through a gateway. |
| `agent.llm.gateway.url` / `.apiStyle` / `.headers` | empty | Gateway settings (headers are plain values, not secrets). |
| `agent.llm.models.{orchestrator,log,trace,health}` | `""` | Model per role; empty: the agent defaults. |
| `agent.dynatrace.environmentUrl` | `""` | `https://<id>.apps.dynatrace.com`; empty: Dynatrace reads off. |
| `agent.datadog.site` | `datadoghq.com` | Datadog site. |
| `agent.splunk.url` / `.insecure` | `""` / `false` | Splunk management address and TLS verification. |
| `agent.logLevel` | `metadata` | AI step logging: `off`, `metadata` or `full`. |
| `agent.connectors` | `[]` | Connectors (`tool`, `transport`, `capabilities`, `credential` or `secretRef`, optional `vendor`, `maxConcurrent`, `rateLimitPerMinute`, `cliVersion`, `mcpUrl`). |
| `agent.resources` / security contexts / `extraEnv` / volumes / scheduling | see values.yaml | uid 10001, read-only root with `/tmp` as an emptyDir. |
| `secretsStore.provider` | `azure` | SecretProviderClass provider (`azure`, `aws`, `gcp`, `vault`). |
| `secretsStore.apiVersion` | `secrets-store.csi.x-k8s.io/v1` | API version of SecretProviderClass. |
| `secretsStore.agent.enabled` / `.parameters` / `.secretObjects` | `false` / `{}` / `[]` | SecretProviderClass mounted on the agent (file mode). |
| `secretsStore.api.enabled` / `.parameters` / `.secretObjects` | `false` / `{}` / `[]` | SecretProviderClass mounted on the API to sync its Secrets. |
| `networkPolicy.enabled` | `false` | Create NetworkPolicies. |
| `networkPolicy.webIngressFrom` | `[]` (anyone) | Peers allowed to reach web. |
| `networkPolicy.databaseTo` | `[]` (any address) | Peers the API may reach on the database port. |
| `networkPolicy.agentEgressTo` | `[]` (any address) | Peers the agent may reach on 443. |
| `networkPolicy.agentExtraEgressPorts` | `[]` | Extra agent egress ports (Splunk 8089, a gateway port). |
