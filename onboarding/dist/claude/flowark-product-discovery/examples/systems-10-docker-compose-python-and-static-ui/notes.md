# Why this output

- **Platform (30).** The deploy runs `docker compose -f deploy/compose.<env>.yaml up -d` over ssh, so those files are
  the deployment: `container_service` (`docker-compose`) on the data-centre hosts. The root `docker-compose.yml` is
  local development only and is ignored (`systems-80-exclusions`).
- **Database (50).** `db` is in the deployed Compose file: one system with an endpoint per environment.
- **Log fields without Kubernetes (60, "Where a field comes from").**
  - Source 2: the `splunk` logging driver gives `index` (per environment), `source` and `sourcetype` as Splunk
    receives them. `source` identifies the application (role `stream`).
  - Source 4: the user's sample confirms those names and adds `host`; its values come from the deploy matrix.
  - Source 3: `python-json-logger` writes JSON with `level` and `message`; the middleware writes `correlation_id`,
    the `identifierField`.
  - `DD_SERVICE` and `DD_ENV` give the Datadog `service` and `env` tag.
- **React UI (60, "Static front ends").** `bkg-web` is static files on S3 and CloudFront: kind `ui`, platform
  `static_hosting`, **no server logs**, so no Splunk fields, and the API's fields are not copied onto it. Its
  browser monitoring (`datadogRum.init`, `service: 'bkg-web'`) gives the Datadog fields. The RUM application id and
  client token are not in the repo and are left out.
