# Example 10: Python service under Docker Compose on a server, and a React UI on static hosting

No Kubernetes anywhere. The log fields come from the Compose logging driver, the application's logging
configuration and one sample line from the user.

## Setup answers

- Product **Bookings**, GitHub organization `acme`, scope rule `bkg-*`
- Flowark environments `test`, `prod`. The repos spell them `test` and `prod`.
- Flowark tools: `Splunk` (logging), `Datadog` (apm)
- No platforms exist in Flowark yet. The Docker hosts are VMs in the company data centre DC1.
- Sample line pasted by the user for **Splunk, an application on a Docker host**:
  `index=bkg_prod host=bkg-app-01.prod.acme.internal source=bkg-api sourcetype=_json {"timestamp":"2026-03-02T10:15:04Z","level":"INFO","logger":"bkg.api","message":"booking created","correlation_id":"c-81f2"}`

## Repo `acme/bkg-api` (class `app`)

`pyproject.toml`: `fastapi = "^0.115"`, `uvicorn`, `sqlalchemy`, `python-json-logger`, `ddtrace`; `version = "2.4.1"`.
`README.md` first line: "Bookings API: creates and lists bookings."

`deploy/compose.prod.yaml`
```yaml
services:
  api:
    image: registry.acme.internal/bkg-api:${TAG}
    container_name: bkg-api
    environment:
      DATABASE_URL: postgresql+psycopg://bkg:${DB_PASSWORD}@db:5432/bookings
      DD_SERVICE: bkg-api
      DD_ENV: prod
    logging:
      driver: splunk
      options:
        splunk-url: https://hec.splunk.acme.internal:8088
        splunk-token: ${SPLUNK_HEC_TOKEN}
        splunk-index: bkg_prod
        splunk-source: bkg-api
        splunk-sourcetype: _json
        splunk-format: json
  db:
    image: postgres:16
    container_name: bkg-db
    volumes: [ "pgdata:/var/lib/postgresql/data" ]
```

`deploy/compose.test.yaml`: the same, with `DD_ENV: test` and `splunk-index: bkg_test`.

`docker-compose.yml` (repository root): `api` built from `.`, `db`, and `localstack`, with the comment
"local development only".

`.github/workflows/deploy.yml` (excerpt)
```yaml
jobs:
  deploy:
    strategy: { matrix: { include: [ { env: test, host: bkg-app-01.test.acme.internal }, { env: prod, host: bkg-app-01.prod.acme.internal } ] } }
    steps:
      - run: ssh deploy@${{ matrix.host }} "docker compose -f deploy/compose.${{ matrix.env }}.yaml up -d"
```

`bkg/logging.py` (excerpt)
```python
from pythonjsonlogger import jsonlogger
formatter = jsonlogger.JsonFormatter("%(asctime)s %(levelname)s %(name)s %(message)s",
                                     rename_fields={"asctime": "timestamp", "levelname": "level", "name": "logger"})
```

`bkg/middleware.py`: reads the `X-Correlation-ID` header and adds it to every log record as `correlation_id`.

`bkg/repository.py`: SQLAlchemy model `Booking` with `__tablename__ = "bookings"`, read and written.

## Repo `acme/bkg-web` (class `ui`)

`package.json`: `react` 18, `vite`, `@datadog/browser-rum`; `version` `1.3.0`.

`src/main.tsx` (excerpt)
```ts
datadogRum.init({ applicationId: import.meta.env.VITE_DD_APP_ID, clientToken: import.meta.env.VITE_DD_CLIENT_TOKEN,
                  service: 'bkg-web', env: import.meta.env.VITE_ENV });
```

`.env.test`: `VITE_ENV=test`, `VITE_API_URL=https://bookings-api.test.acme.com`.
`.env.prod`: `VITE_ENV=prod`, `VITE_API_URL=https://bookings-api.acme.com`.

`src/api/bookings.ts`: `fetch(`${import.meta.env.VITE_API_URL}/api/bookings`)`.

`.github/workflows/deploy.yml`: `aws s3 sync dist/ s3://bkg-web-${ENV} --region eu-west-1`, then
`aws cloudfront create-invalidation`.

`CODEOWNERS` in both repos: `* @acme/bookings-team`.
