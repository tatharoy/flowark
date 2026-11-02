# Flowark

Flowark is a monorepo for frontend, backend, and model services.

## Repository structure

```text
flowark/
├─ README.md
├─ .gitignore
├─ .dockerignore
├─ docker-compose.yml
├─ apps/
│  ├─ flowark-web/
│  ├─ flowark-api-service/
│  └─ flowark-model/
├─ infra/
├─ scripts/
├─ docs/
└─ .github/
```

## Apps

- `apps/flowark-web` - React frontend application
- `apps/flowark-api-service` - Spring Boot API service
- `apps/flowark-model` - Java 21 model library (not runnable; builds a model JAR only)

This repository is intentionally structured so each application can be built, tested, and deployed independently while still being managed from a single monorepo.
