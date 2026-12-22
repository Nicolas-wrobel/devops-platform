# Architecture

Current, factual state of the stack — what exists today, not the roadmap
(see [PROJECT_GUIDE.md](PROJECT_GUIDE.md) for goals/roadmap, and
[DEVELOPMENT.md](DEVELOPMENT.md) for how to run it).

------------------------------------------------------------------------

## Current stack

| Layer          | Technology                                              |
|----------------|----------------------------------------------------------|
| Backend        | Spring Boot (parent `spring-boot-starter-parent:4.0.11`), Java 21, Maven |
| Frontend       | React 19, TypeScript, Vite, Tailwind CSS v4, shadcn/ui (Base UI primitives), Vitest + React Testing Library (see [ADR-0023](DECISIONS/0023-frontend-design-system-and-testing.md)) |
| Database       | PostgreSQL 16                                             |
| Infrastructure | Docker, Docker Compose, Git, Makefile, Bash scripts        |
| Migrations     | Flyway (see [ADR-0006](DECISIONS/0006-adopt-flyway-with-first-module.md)) |
| Observability  | Micrometer + Prometheus (see [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md)) + Grafana (see [ADR-0015](DECISIONS/0015-grafana-for-metrics-visualization.md)); basic RED/USE dashboard (see [ADR-0016](DECISIONS/0016-basic-technical-dashboard.md)) plus custom `Deployment` business metrics (see [ADR-0021](DECISIONS/0021-deployment-business-metrics.md)) |
| Security       | Spring Security, JWT via OAuth2 Resource Server (see [ADR-0017](DECISIONS/0017-jwt-based-authentication-strategy.md)/[ADR-0018](DECISIONS/0018-jwt-implementation-resource-server-hs256-dual-chains.md)) |
| Logging        | Plain text in dev/tests, JSON lines (ECS) in prod-like deployments (see [ADR-0029](DECISIONS/0029-production-runtime-defaults.md)) |
| Dependencies   | Dependabot security + weekly version updates (`.github/dependabot.yml`) for Maven, npm, Docker images and GitHub Actions |
| Kubernetes     | Local kind cluster, plain manifests + Kustomize, 2 backend replicas (see [ADR-0030](DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md)) |

Backend dependencies currently wired: `spring-boot-starter-webmvc`,
`spring-boot-starter-data-jpa`, `spring-boot-starter-validation`,
`spring-boot-starter-actuator` (see
[ADR-0004](DECISIONS/0004-actuator-vs-custom-health.md)) with
`micrometer-registry-prometheus` for the `/actuator/prometheus` metrics
endpoint (see [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md)),
`spring-boot-starter-flyway`
+ `flyway-database-postgresql` (see
[ADR-0006](DECISIONS/0006-adopt-flyway-with-first-module.md)), MapStruct (see
[ADR-0007](DECISIONS/0007-mapstruct-for-entity-dto-mapping.md)), the PostgreSQL
driver, and `spring-boot-devtools` for local development.

Three business modules are built and merged, all package-by-feature under
`com.devops_platform.backend.*`, with cross-cutting exception handling in
`com.devops_platform.backend.common`: `Environment` (full CRUD under
`/api/environments`), `Application` (full CRUD under `/api/applications`,
plus its `ApplicationEnvironment` link to `Environment`), and `Deployment`
(`/api/deployments`, create + `/start` only — no `PUT`/`DELETE`, see
[ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md)). See
[ADR-0005](DECISIONS/0005-package-by-feature-for-business-modules.md) for the
package layout convention and
[ADR-0008](DECISIONS/0008-problemdetail-as-api-error-convention.md) for the API
error convention. `Deployment` additionally introduces a `PENDING → RUNNING →
SUCCESS|FAILED` state machine driven by a `@Scheduled` background job
(`DeploymentCompletionScheduler`) and custom Micrometer business metrics
(`DeploymentMetricsRegistry`) — see [ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md)
and [ADR-0021](DECISIONS/0021-deployment-business-metrics.md).

------------------------------------------------------------------------

## Repository structure

```
devops-platform/
├── apps/
│   ├── backend/    # Spring Boot API — Dockerfile (prod) + Dockerfile.dev
│   └── frontend/   # React + Vite app — Dockerfile (prod) + Dockerfile.dev
├── infra/
│   ├── docker/     # compose.yml (base) + compose.dev.yml / compose.prod.yml + .env.{dev,prod,example}
│   ├── grafana/    # provisioning/ (data source) + dashboards/ (JSON), see ADR-0028
│   └── k8s/        # kind config + Kustomize manifests (db, backend, frontend), see ADR-0030
├── docs/
│   ├── PROJECT_GUIDE.md
│   ├── ARCHITECTURE.md
│   ├── DEVELOPMENT.md
│   └── DECISIONS/
├── scripts/        # dc-dev.sh / dc-prod.sh — docker compose wrappers
├── Makefile
└── README.md
```

`apps/*` are independent, self-contained projects — each owns its own
Dockerfile and dependency manifest. `infra/docker/` is the single source of
truth for how services are wired together (ports, env, healthchecks,
`depends_on`).

------------------------------------------------------------------------

## Container architecture

Three Compose files, layered (rationale in
[ADR-0002](DECISIONS/0002-docker-compose-env-split.md)):

- **`compose.yml`** (base, shared by dev and prod)
  - `db` (Postgres 16) with a `pg_isready` healthcheck.
  - `backend` — reads DB connection info from env vars, has a healthcheck
    hitting `/actuator/health` (curl), and `depends_on: db: condition:
    service_healthy`.
  - `frontend` — `depends_on: backend: condition: service_healthy`.
  - This chain guarantees Postgres is ready before the backend starts, and
    the backend is healthy before the frontend starts.
  - `prometheus` (see [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md))
    — image pinned to `prom/prometheus:v3.13.1`, config bind-mounted from
    `infra/docker/prometheus.yml`, data persisted in a named
    `prometheus_data` volume, healthcheck via `wget --spider` against
    `/-/healthy`. Scrapes `backend:8080/actuator/prometheus` by Compose
    service-name DNS — no explicit `networks:` needed, same mechanism `db`
    and `backend` already rely on. No `depends_on` on `backend`: a
    momentarily-down scrape target just retries on the next interval.
  - `grafana` (see [ADR-0015](DECISIONS/0015-grafana-for-metrics-visualization.md))
    — image pinned to `grafana/grafana:13.1.1`, admin credentials from
    `GF_SECURITY_ADMIN_USER`/`GF_SECURITY_ADMIN_PASSWORD`, data persisted
    in a named `grafana_data` volume, healthcheck via `wget --spider`
    against `/api/health`. `depends_on: prometheus: condition:
    service_healthy` — unlike Prometheus's own scrape loop, Grafana
    queries Prometheus on demand, so it waits for Prometheus's healthcheck
    to actually pass before starting. The Prometheus data source
    (`http://prometheus:9090`, same service-name DNS mechanism) and the
    dashboards are provisioned from `infra/grafana/` at startup — see
    [ADR-0028](DECISIONS/0028-grafana-provisioning-as-code.md).

- **`compose.dev.yml`** — hot-reload setup:
  - `backend` builds from `Dockerfile.dev` (no `COPY`; source is bind-mounted
    from `apps/backend`), runs `mvn -DskipTests spring-boot:run`.
  - `frontend` builds from `Dockerfile.dev`, bind-mounts `apps/frontend`,
    runs `npm run dev -- --host 0.0.0.0 --port 5173`.
  - Ports exposed on the host via `${SPRING_BOOT_PORT}` / `${REACT_PORT}` /
    `${POSTGRES_PORT}` / `${PROMETHEUS_PORT}` / `${GRAFANA_PORT}`.

- **`compose.prod.yml`** — immutable artifact setup:
  - `backend` builds from the multi-stage `Dockerfile` (Maven build stage →
    `eclipse-temurin:21-jre` runtime stage, packaged jar), and logs JSON
    lines (`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`, see
    [ADR-0029](DECISIONS/0029-production-runtime-defaults.md)).
  - `frontend` builds from the multi-stage `Dockerfile` (Node build stage →
    static files served by `nginx:1.30.9-alpine`).
  - No bind mounts — containers run what was actually built into the image.
  - `db` has no host port mapping — only reachable by `backend` over the
    compose network (dev keeps `${POSTGRES_PORT}` exposed for local tooling).
  - `prometheus` exposes the same `${PROMETHEUS_PORT}` as dev — no dev/prod
    behavioral split for this service.
  - `grafana` exposes the same `${GRAFANA_PORT}` as dev — no dev/prod
    behavioral split for this service either.

Local URLs: frontend `:5173` (dev) / `:80` (prod), backend `:8080`,
Postgres `:5432` (dev only), Prometheus UI `:9090`, Grafana UI `:3000` (container
port — actual host port set by `${GRAFANA_PORT}`).

------------------------------------------------------------------------

## Kubernetes architecture

A second way to run the same production images, on a local kind cluster
(`infra/k8s/`, `make k8s-up` — rationale in
[ADR-0030](DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md)),
all in the `devops-platform` namespace:

- **`db`** — `StatefulSet` (1 replica, `postgres:16.14`) with a 1 Gi
  `PersistentVolumeClaim` from a `volumeClaimTemplate`, `pg_isready`
  probes, and a headless `Service` named `db`.
- **`backend`** — `Deployment` with **2 replicas** and a zero-downtime
  rolling update (`maxUnavailable: 0`). An init container waits for `db`;
  startup/liveness/readiness probes hit `/actuator/health/{liveness,readiness}`
  (readiness includes the DB, liveness doesn't). Non-root (UID 10001),
  read-only root filesystem, all capabilities dropped. `ClusterIP`
  `Service` named `backend`, so the frontend's nginx `proxy_pass
  http://backend:8080` works unchanged.
- **`frontend`** — `Deployment` (nginx, same image as `compose.prod.yml`)
  behind a `NodePort` `Service` (30080), mapped by kind to `localhost:8081`.
- **Configuration** — Kustomize `configMapGenerator` (`backend-config`:
  DB URL, encoder id, demo data, `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`,
  JVM heap sizing) and `secretGenerator` (`backend-secrets`, from the
  gitignored `infra/k8s/secrets.env`). Generated names carry a content
  hash, so a config change rolls the pods.

Several backend replicas are safe because of the earlier groundwork: SKIP
LOCKED completion job (ADR-0027), DB-enforced single running deployment
(ADR-0026), advisory-locked demo seeding, Flyway's own migration lock, and
stateless JWT auth. Prometheus and Grafana are not deployed to the cluster.

------------------------------------------------------------------------

## Current progress

Completed:

-   Monorepo created
-   Backend initialized
-   Frontend initialized
-   PostgreSQL with Docker
-   Compose base/dev/prod
-   Dockerfiles
-   Environment files strategy
-   Makefile
-   Startup scripts
-   README
-   Spring Boot Actuator health/info endpoints
-   Docker healthcheck for the backend
-   Frontend ↔ backend proxy and health display
-   First clean Git commits, trunk-based workflow defined
-   First business module: `Environment` CRUD, with Flyway migrations,
    MapStruct mapping, RFC 7807 error responses, and a three-tier test suite
    (unit, Testcontainers persistence, Testcontainers API) — see
    [ADRs 0005-0010](DECISIONS/)
-   CI via GitHub Actions — backend tests + frontend lint/build on every
    push/PR to `main` — see [ADR-0011](DECISIONS/0011-ci-with-github-actions.md)
-   Container hardening — non-root prod backend, alpine JRE runtime, pinned
    base-image versions, consistent healthchecks — see
    [ADR-0012](DECISIONS/0012-container-hardening.md)
-   Metrics endpoint (`/actuator/prometheus` via Micrometer) and a
    Prometheus service scraping it, both wired into the Compose stack — see
    [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md)
-   Grafana wired into the Compose stack, connected to Prometheus as a
    data source — see
    [ADR-0015](DECISIONS/0015-grafana-for-metrics-visualization.md)
-   Basic technical dashboard (RED + USE) — see
    [ADR-0016](DECISIONS/0016-basic-technical-dashboard.md)
-   Grafana provisioned as code: data source (fixed UID `prometheus`) and
    dashboards loaded at startup from `infra/grafana/provisioning/` and
    `infra/grafana/dashboards/`, read-only, UI saves disabled — see
    [ADR-0028](DECISIONS/0028-grafana-provisioning-as-code.md)
-   Security foundation — JWT authentication (OAuth2 Resource Server),
    role-based authorization, CORS/security headers, CI dependency/
    secret/container scanning — see [ADRs 0017-0019](DECISIONS/)
-   Second business module: `Application` CRUD plus its
    `ApplicationEnvironment` link to `Environment`, and a first usable
    React frontend (react-router, axios, Tailwind CSS; login +
    `Environment`/`Application` CRUD pages)
-   Third business module: `Deployment` — state machine with a
    `@Scheduled` completion job and custom Micrometer business metrics,
    plus a `Deployments` React page — see [ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md)
    and [ADR-0021](DECISIONS/0021-deployment-business-metrics.md)
-   Public aggregate stats endpoint (`GET /api/public/stats`, counts +
    success rate only, unauthenticated) — see [ADR-0022](DECISIONS/0022-public-aggregate-stats-endpoint.md)
-   Frontend visual/UX redesign — shadcn/ui design system (Base UI
    primitives, CSS-variable theming, dark mode), all four existing
    pages migrated, a new public `LandingPage` (`/`, live stats) and
    authenticated `DashboardPage` (`/dashboard`, summary + recent
    deployments with status badges), Vitest + React Testing Library
    added as the frontend test runner — see [ADR-0023](DECISIONS/0023-frontend-design-system-and-testing.md)
-   Pre-Kubernetes hardening — fail-fast secrets, database-enforced single
    running deployment, multi-replica-safe completion job, Grafana as code,
    production runtime defaults (structured logs, OSIV off), Dependabot
    version updates — see [ADRs 0025-0029](DECISIONS/)
-   Local Kubernetes — kind cluster, Kustomize manifests, 2 backend
    replicas with probes, StatefulSet + PVC for Postgres — see
    [ADR-0030](DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md)

See [DEVELOPMENT.md](DEVELOPMENT.md) for day-to-day commands, and the
[README](../README.md#limitations) for what is deliberately out of scope.
