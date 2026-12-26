# Why this output

- **UI (20).** The repo has React and Vite, the nginx image only copies `dist/`, and there are no API routes. So it is
  `application` with kind `ui`. The UI's public host goes in `metadata.endpoints` for reference. The UI calls the
  gateway's host (`VITE_API_BASE`), which resolves to `shop-gateway` through its ingress hostname. The call is
  internal, so it goes to `resources-used.json` and creates no new system.
- **Gateway (20).** `kong.yaml` holds only routes and plugins, with no business code, so it is type `gateway` with
  kind `api_gateway`.
  - The backends `order-api.shop-<env>.svc.cluster.local` are Kubernetes Service names of systems already in the
    inventory (`knownSystems`), so they are internal calls, not new systems.
  - The `correlation-id` plugin sets the header `X-Correlation-ID`, which becomes the gateway's `identifierField`.
- **Platform (30).** `az aks get-credentials -n acme-aks-weu` matches the existing Flowark platform
  `Azure AKS westeurope`, so the systems reference it by name and `platforms.json` is empty. That platform already
  carries the cluster field.
- **Attributes (60).**
  - The Kong chart names its Deployment `<release>-kong`, so the deployment name is `shop-gateway-kong`, not the
    release name. The report lists it under "check against a sample log".
  - The namespaces come from `-n shop-$(env)`.
- **Language.** The gateway has no language. It is configuration only, so `language` is left out.
