# DevOps Platform

[![CI](https://github.com/Nicolas-wrobel/devops-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/Nicolas-wrobel/devops-platform/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4.0-6DB33F)
![React 19](https://img.shields.io/badge/React-19-61DAFB)
![Kubernetes](https://img.shields.io/badge/Kubernetes-kind-326CE5)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

An internal platform for tracking a company's **applications**, the
**environments** they run in, and their **deployment history**. It's a
portfolio project: deployments are *simulated* (nothing is actually
shipped anywhere), so the effort goes into the engineering around the
product. That means a real state machine and background job, security,
observability, CI, containers and Kubernetes, all built step by step with
production-like practices. Every significant choice is recorded in an
[Architecture Decision Record](docs/DECISIONS/) (30 so far).

![Dashboard](docs/screenshots/dashboard.png)

---

## Highlights

- **Deployment state machine**: `PENDING → RUNNING → SUCCESS | FAILED`, an
  append-only history, and a `@Scheduled` job that completes deployments
  with a simulated duration and failure rate
  ([ADR-0020](docs/DECISIONS/0020-deployment-status-model-and-scheduler.md)).
- **Correct under concurrency, with tests that prove it**. "Only one
  running deployment per application/environment" is enforced by a
  PostgreSQL partial unique index, not just a check in Java
  ([ADR-0026](docs/DECISIONS/0026-database-enforced-single-running-deployment.md)).
  The completion job claims rows with `FOR UPDATE SKIP LOCKED`, so any
  number of replicas can run it
  ([ADR-0027](docs/DECISIONS/0027-multi-replica-safe-completion-job.md)).
  Deterministic tests play two replicas against a real Postgres.
- **Security**: stateless JWT authentication (OAuth2 Resource Server), with
  separate filter chains for the API (JWT) and for metrics scraping
  (Basic). There is an `ADMIN` role for writes and a `METRICS` role for
  Prometheus. The app refuses to start without its secrets. Images run as
  non-root ([ADR-0017](docs/DECISIONS/0017-jwt-based-authentication-strategy.md),
  [0018](docs/DECISIONS/0018-jwt-implementation-resource-server-hs256-dual-chains.md),
  [0025](docs/DECISIONS/0025-fail-fast-secrets-and-property-gated-seeder.md)).
- **Observability**: Micrometer metrics, including custom deployment
  business metrics, scraped by Prometheus. A Grafana dashboard covers
  RED/USE plus business panels and is **provisioned as code**. Production
  logs are structured JSON
  ([ADR-0013](docs/DECISIONS/0013-prometheus-metrics-scraping.md),
  [0021](docs/DECISIONS/0021-deployment-business-metrics.md),
  [0028](docs/DECISIONS/0028-grafana-provisioning-as-code.md),
  [0029](docs/DECISIONS/0029-production-runtime-defaults.md)).
- **Kubernetes**: one command deploys to a local kind cluster. The backend
  runs 2 replicas with startup/liveness/readiness probes, Postgres runs as a
  StatefulSet with a persistent volume, and config/secrets come from
  Kustomize generators. Failure scenarios were exercised for real: killing
  a backend pod under load caused 0 failed requests, and data survived the
  loss of the database pod
  ([ADR-0030](docs/DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md)).
- **CI and supply chain**: GitHub Actions runs backend tests (Testcontainers),
  frontend lint/test/build, `npm audit`, gitleaks secret scanning and Trivy
  image scanning on every PR. Branch protection requires all four jobs.
  Dependabot handles security and version updates, and actions are pinned
  to commit SHAs ([ADR-0011](docs/DECISIONS/0011-ci-with-github-actions.md),
  [0019](docs/DECISIONS/0019-ci-security-scanning.md)).

## Screenshots

| Public landing page (live stats) | Deployments |
|---|---|
| ![Landing page](docs/screenshots/landing.png) | ![Deployments](docs/screenshots/deployments.png) |

<details>
<summary>Dark mode</summary>

![Dashboard in dark mode](docs/screenshots/dashboard-dark.png)

</details>

## Architecture

```mermaid
flowchart LR
    user(["Browser"])

    subgraph frontend ["frontend · nginx"]
        spa["React SPA<br/>static files"]
        proxy["/api/* reverse proxy"]
    end

    subgraph backend ["backend · Spring Boot"]
        api["REST API<br/>JWT auth"]
        job["Completion job<br/>@Scheduled · SKIP LOCKED"]
        metrics["/actuator/prometheus"]
    end

    db[("PostgreSQL<br/>Flyway migrations")]
    prom["Prometheus"]
    graf["Grafana<br/>dashboards as code"]

    user --> spa
    user -- "/api" --> proxy --> api
    api --> db
    job --> db
    prom -- "scrape (Basic auth)" --> metrics
    graf --> prom
```

The browser only talks to nginx: it serves the React build and proxies
`/api/` to the backend, so everything is same-origin. The backend is a
modular monolith, organized **package-by-feature** (`environment/`,
`application/`, `deployment/`, with shared error handling in `common/`).
Every API error is an RFC 7807 `ProblemDetail`. The schema is owned by
Flyway, and Hibernate only validates it.

The same images run in three setups:

| | Docker Compose — dev | Docker Compose — prod-like | Kubernetes (kind) |
|---|---|---|---|
| Purpose | Day-to-day coding | Production build, locally | Multi-replica deployment |
| Backend | `mvn spring-boot:run`, hot reload | Packaged jar, non-root JRE image | Same image, **2 replicas** |
| Frontend | Vite dev server | nginx + static build | Same image, NodePort |
| Observability | Prometheus + Grafana | Prometheus + Grafana | — (compose only) |
| Command | `make dev` | `make prod` | `make k8s-up` |

More detail in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Tech stack

| Area | Technologies |
|---|---|
| Backend | Java 21, Spring Boot 4 (Web MVC, Data JPA, Validation, Security, Actuator), MapStruct, Flyway |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS v4, shadcn/ui, React Router, Recharts |
| Data | PostgreSQL 16 |
| Testing | JUnit 5, Mockito, AssertJ, Testcontainers (69 backend tests); Vitest + React Testing Library |
| Infrastructure | Docker (multi-stage, non-root), Docker Compose, kind, Kustomize, Make |
| Observability | Micrometer, Prometheus, Grafana |
| CI / security | GitHub Actions, Trivy, gitleaks, npm audit, Dependabot |

## Getting started

**Prerequisites:** Git, Docker with Compose v2, Make. For Kubernetes, also
[kind](https://kind.sigs.k8s.io/docs/user/quick-start/#installation) and
`kubectl`.

### Option 1: Docker Compose

```bash
git clone https://github.com/Nicolas-wrobel/devops-platform.git
cd devops-platform

cp infra/docker/.env.example infra/docker/.env.dev        # fill in real values
for f in infra/docker/secrets/*.example; do cp "$f" "${f%.example}"; done   # Prometheus scrape credentials
make dev
```

| Service | URL |
|---|---|
| Frontend | http://localhost:5173 |
| Backend API | http://localhost:8080 |
| Prometheus | `http://localhost:${PROMETHEUS_PORT}` |
| Grafana | `http://localhost:${GRAFANA_PORT}` |

Sign in with the `APP_ADMIN_USER` / `APP_ADMIN_PASSWORD` you set. An empty
database is seeded with demo applications, environments and 50
deployments. Use `make prod` for the production build (`.env.prod`).

### Option 2: Kubernetes (kind)

```bash
cp infra/k8s/secrets.env.example infra/k8s/secrets.env   # fill in real values
make k8s-up       # ~2-3 min: cluster, image builds, rollout
# → http://localhost:8081
make k8s-down
```

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for every command, running
the backend/frontend outside Docker, the test suites, and the Kubernetes
failure scenarios to try.

## Engineering process

- **Trunk-based development** on GitHub Flow: every change goes through a
  pull request into a protected `main`, which requires a linear history and
  all four CI jobs. PRs are squash-merged.
- **Decisions are documented** as ADRs in [docs/DECISIONS/](docs/DECISIONS/).
  Each one covers the context, the options considered, the decision and
  its consequences. This includes the trade-offs that were not taken.
- **Tests are layered**: unit tests (Mockito), persistence and API tests on
  a real PostgreSQL (Testcontainers), and deterministic concurrency tests
  for the multi-replica guarantees.

## Limitations

This is a learning and portfolio project. These limitations are known and
deliberate. Each is a scope choice, not an oversight.

**Product**
- **Deployments are simulated.** Duration and outcome are random (10-30 s,
  about 85 % success). Nothing integrates with a real CI/CD system or
  cluster.
- **Single administrator.** One admin account and one metrics account are
  defined through environment variables. There is no user management, no
  sign-up, and no read-only role in the UI.
- **No live updates.** The UI shows deployment status changes on the next
  page load. There is no polling or server-sent events.
- **No pagination.** List endpoints return everything, which is fine for
  demo-sized data.

**Security**
- JWTs are signed with a shared HS256 secret and last one hour. There is no
  refresh token and no server-side revocation, so logging out only
  discards the token client-side.
- The token is stored in `localStorage`, where an XSS flaw could read it.
  This is mitigated by a strict Content-Security-Policy, but an
  `HttpOnly` cookie would be the safer design.
- There is no TLS anywhere. Every local setup uses plain HTTP.

**Infrastructure**
- **Kubernetes is local-only.** Images are built locally and loaded into
  kind; none are published to a registry. There is no Ingress or TLS, and
  no Helm chart or per-environment overlays.
- **Single PostgreSQL instance.** It has no replication and no backups or
  restore procedure, in Compose or in Kubernetes.
- **Secrets come from gitignored local files.** There is no secret manager
  (Vault, Sealed Secrets, External Secrets).
- **Prometheus and Grafana run only in the Compose stack.** Scraping
  several replicas in Kubernetes would need service discovery.
- The frontend container runs the stock nginx image as root. The backend
  runs non-root with a read-only filesystem.

**Observability and delivery**
- Metrics only: there is no log aggregation, distributed tracing or
  alerting.
- CI tests and scans everything but never boots the full stack (no
  end-to-end or smoke test), and there is no continuous deployment.

## Possible next steps

Ideas that were considered and deliberately left out:
- DORA metrics (deployment frequency, change failure rate, time to restore)
  computed from the deployment history.
- A promotion rule (dev → staging → prod) with rollback.
- Live deployment status via server-sent events.
- An OpenAPI contract with generated TypeScript types.
- Publishing images to GHCR from CI, a Helm chart, and an Ingress with TLS.
- Prometheus Operator in the cluster, Loki for logs, OpenTelemetry tracing,
  and alerting rules.

## Documentation

| Document | Contents |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Stack, repository layout, Compose and Kubernetes architecture |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | All commands, tests, verification steps, Kubernetes checks |
| [docs/PROJECT_GUIDE.md](docs/PROJECT_GUIDE.md) | Goals, product scope, roadmap |
| [docs/DECISIONS/](docs/DECISIONS/) | Architecture Decision Records 0001-0030 |

## License

[MIT](LICENSE) © 2026 Nicolas Wrobel
