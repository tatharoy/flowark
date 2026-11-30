# Example 03: React UI and a Kong API gateway on an existing AKS platform

## Setup answers

- Product **Shop**, GitHub organization `acme`, scope rule: GitHub topic `product-shop`
- Flowark environments `dev`, `prod`. The repos spell them `dev` and `prod`.
- Flowark tools: `Kibana` (logging, Elastic Agent on Kubernetes)
- Field conventions confirmed: `kubernetes.deployment.name`, `kubernetes.namespace`
- Existing Flowark platforms: `Azure AKS westeurope`, which is shared and already holds the cluster field
- Already in the inventory from batch 1: `order-api` and `catalog-api` (repos `shop-order-api`, `shop-catalog-api`)

## Repo `acme/shop-web` (class `ui`)

`package.json` (excerpt)
```json
{ "name": "shop-web", "version": "1.12.0",
  "dependencies": { "react": "18.3.1", "react-dom": "18.3.1", "react-router-dom": "6.23.0", "axios": "1.7.2" },
  "devDependencies": { "vite": "5.2.0", "typescript": "5.4.5" } }
```

`.env.development`: `VITE_API_BASE=https://api.dev.shop.acme.com`
`.env.production`: `VITE_API_BASE=https://api.shop.acme.com`

`src/api/client.ts`: `axios.create({ baseURL: import.meta.env.VITE_API_BASE })`. It calls `GET /api/catalog/products`
and `POST /api/orders`.

`Dockerfile`: `FROM nginx:1.25-alpine`, `COPY dist/ /usr/share/nginx/html`. The nginx config serves files only.

`chart/values-dev.yaml` and `chart/values-prod.yaml`: ingress host `shop.dev.acme.com` / `shop.acme.com`, `namespace: shop-<env>`.

`azure-pipelines.yml` (excerpt)
```yaml
- script: az aks get-credentials -n acme-aks-weu -g rg-platform-weu
- script: helm upgrade --install shop-web ./chart -n shop-$(env) -f chart/values-$(env).yaml
```

`CODEOWNERS`: `* @acme/shop-frontend`

## Repo `acme/shop-gateway` (class `app`)

`kong/kong.yaml` (declarative config)
```yaml
_format_version: "3.0"
services:
  - name: orders
    url: http://order-api.shop-${ENV}.svc.cluster.local:8080
    routes: [{ name: orders, paths: [/api/orders] }]
  - name: catalog
    url: http://catalog-api.shop-${ENV}.svc.cluster.local:8080
    routes: [{ name: catalog, paths: [/api/catalog] }]
plugins:
  - name: correlation-id
    config: { header_name: X-Correlation-ID, generator: uuid }
```

`chart/Chart.yaml`: depends on the `kong` chart, version `2.38.0` (Kong Gateway 3.6). Values `ingress.hostname: api.<env>.shop.acme.com`.

`azure-pipelines.yml`: `helm upgrade --install shop-gateway ./chart -n shop-$(env)` on cluster `acme-aks-weu`.

`CODEOWNERS`: `* @acme/shop-platform`
