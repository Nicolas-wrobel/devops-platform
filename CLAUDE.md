# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project status

**What:** Portfolio-project monorepo, grown step by step. Backend has three business modules — `Environment` CRUD, `Application` CRUD (plus its `ApplicationEnvironment` link to `Environment`), and `Deployment` (create + `/start` only, no `PUT`/`DELETE` — an append-only record of a `PENDING → RUNNING → SUCCESS|FAILED` state machine, see ADR-0020) — each package-by-feature, cross-cutting concerns under `common/`, with Flyway-managed schema migrations. `Deployment`'s `RUNNING → SUCCESS|FAILED` transition is driven by a `@Scheduled` background job (`DeploymentCompletionScheduler`, safe with several replicas via `FOR UPDATE SKIP LOCKED` — ADR-0027), and it's instrumented with custom Micrometer business metrics (`DeploymentMetricsRegistry` — see ADR-0021). The backend also exposes a narrow public endpoint, `GET /api/public/stats` (aggregate counts + success rate only, unauthenticated — see ADR-0022), feeding the frontend's public landing page. Frontend is a React app (react-router, axios, Tailwind CSS v4, shadcn/ui design system on Base UI primitives — see ADR-0023) with a public landing page (`/`), an authenticated dashboard overview (`/dashboard`), and CRUD/action pages for all three modules (`Environments`, `Applications`, `Deployments`); Vitest + React Testing Library is the frontend test runner. Backend logs are plain text in dev/tests and JSON (ECS) in prod-like deployments via `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`; `open-in-view` is off, so entity→DTO mapping must stay inside service transactions (ADR-0029). A local Kubernetes deployment exists (`infra/k8s/`, kind + plain Kustomize manifests, `make k8s-up` — ADR-0030): `db` StatefulSet + PVC, `backend` Deployment with 2 replicas and Actuator liveness/readiness probes (public `/actuator/health/**`; readiness includes the DB, liveness doesn't), `frontend` NodePort on `localhost:8081`; Prometheus/Grafana stay compose-only. Anything run at backend startup must be safe with several replicas booting at once (e.g. `DataSeeder` takes a Postgres advisory lock). `docs/` holds [PROJECT_GUIDE.md](docs/PROJECT_GUIDE.md) (goals/roadmap), [ARCHITECTURE.md](docs/ARCHITECTURE.md) (current stack/layout), [DEVELOPMENT.md](docs/DEVELOPMENT.md) (commands/verification), and `DECISIONS/` (ADRs, currently 0001-0030). CI is in place via GitHub Actions (`.github/workflows/ci.yml`, see ADR-0011) — backend tests + frontend lint/test/build on every push/PR to `main`, plus dependency/secret/container security scanning (ADR-0019); branch protection enabled on `main` (PR + all 4 CI jobs required, linear history — see [Git workflow](#git-workflow)). Container images are hardened (non-root prod backend, pinned base-image versions, consistent healthchecks across all services — `db`, `backend`, `frontend`, `prometheus`, `grafana`, see ADR-0012). Security foundation is done: JWT authentication via OAuth2 Resource Server with a dual Basic/JWT filter chain, role-based authorization (`ADMIN` for writes, a dedicated `METRICS` role for Prometheus scraping — ADR-0017/ADR-0018). Observability foundation is done: the backend exposes `/actuator/prometheus` (Micrometer), scraped by a `prometheus` service (ADR-0013), visualized via a `grafana` service connected to Prometheus as a data source (ADR-0015), with a basic technical dashboard covering RED (request rate/errors/latency) and USE (JVM heap/CPU, Hikari pool) panels plus the `Deployment` business metrics panels (ADR-0016/ADR-0021). Grafana is provisioned as code (ADR-0028): data source (fixed UID `prometheus`) and dashboards load at startup from `infra/grafana/provisioning/` and `infra/grafana/dashboards/` — dashboards must be exported in the **classic** JSON format (Grafana 13 file provisioning rejects the v2 schema), and UI saves are disabled (edit → export → commit).

**Why:** Repo is grown step by step with production-like practices. Roadmap: API contract + frontend/backend integration (done) → first domain module (done — `Environment` CRUD, ADRs 0005-0010) → CI (done — GitHub Actions, ADR-0011) → containerization (done — hardening, ADR-0012) → observability (done — Actuator/Micrometer + Prometheus + Grafana + basic dashboard, ADR-0013/ADR-0015/ADR-0016) → security foundation (done — JWT, roles, CORS, CI scanning, ADR-0017/0018/0019) → product foundation (done — `Application` module + relationship + first React UI) → deployment domain (done — `Deployment` state machine, `@Scheduled` job, business metrics, ADR-0020/0021) → frontend visual/UX redesign (done — shadcn/ui design system, public landing page, dashboard overview, Vitest, ADR-0022/0023) → Kubernetes (done — local kind cluster, ADR-0030). **The project was wrapped up after this step (Dec 2026):** Helm, showcase features, tracing/alerting/backups are deliberately out of scope and listed under README → Limitations — don't propose them unprompted.

**How:** `Environment` (see [`apps/backend/src/main/java/com/devops_platform/backend/environment/`](apps/backend/src/main/java/com/devops_platform/backend/environment/)) is the reference implementation of the full-CRUD module shape — `Application` follows it closely. `Deployment` (see [`apps/backend/src/main/java/com/devops_platform/backend/deployment/`](apps/backend/src/main/java/com/devops_platform/backend/deployment/)) deliberately diverges where the domain calls for it (no `PUT`/`DELETE`, a state machine instead of plain field updates, a dedicated `@Scheduled` component, a dedicated Micrometer metrics component) — follow whichever shape fits when adding the next domain module.

## Repository structure

```
devops-platform/
  apps/
    backend/   # Spring Boot API (Java 21, Maven)
    frontend/  # React 19 + TypeScript app (Vite)
  infra/
    docker/    # compose.yml (base) + compose.dev.yml / compose.prod.yml overlays + .env.{dev,prod,example}
    grafana/   # provisioning/ + dashboards/ (Grafana as code, ADR-0028)
    k8s/       # kind config + Kustomize manifests, secrets.env.example (ADR-0030)
  docs/        # PROJECT_GUIDE.md, ARCHITECTURE.md, DEVELOPMENT.md, DECISIONS/ (ADRs)
  scripts/     # dc-dev.sh / dc-prod.sh — docker compose wrappers
```

## Commands

**What/Why:** Everything runs through `make`, which wraps `scripts/dc-dev.sh` / `scripts/dc-prod.sh`, which wrap `docker compose` with the right `-f` files and `--env-file`. Avoid calling `docker compose` directly — the scripts resolve the project root and pick the correct files automatically.

**Dev stack** (hot-reload: `mvn spring-boot:run` / `vite` dev server, source bind-mounted):
```bash
make dev            # build + start, detached (compose.yml + compose.dev.yml + .env.dev)
make dev-down / dev-logs / dev-ps / dev-build / dev-restart
```

**Prod-like stack locally** (multi-stage builds: jar on eclipse-temurin, static build on nginx):
```bash
make prod
make prod-down / prod-logs / prod-ps / prod-build / prod-restart
```

**Local Kubernetes** (kind; needs `infra/k8s/secrets.env` copied from `secrets.env.example`; frontend on `:8081`; kubeconfig kept in `infra/k8s/.kubeconfig`, not `~/.kube/config`):
```bash
make k8s-up / k8s-status / k8s-down
```

Local URLs: frontend `:5173` (dev) / `:80` (prod), backend `:8080`, Postgres `:5432` (dev only — not exposed on the host in prod).

Env vars live in `infra/docker/.env.dev` / `.env.prod` (see `.env.example` for keys: `POSTGRES_USER/PASSWORD/DB/PORT`, `SPRING_BOOT_PORT`, `REACT_PORT`). Gitignored except `.env.example` — see [Conventions](#conventions).

**Backend** (from `apps/backend/`, outside Docker):
```bash
./mvnw spring-boot:run
./mvnw test
./mvnw test -Dtest=BackendApplicationTests   # single test class
./mvnw package
```
`./mvnw spring-boot:run` needs `SPRING_DATASOURCE_URL/_USERNAME/_PASSWORD`, a reachable Postgres (defaults target `localhost:5432`), and the security settings (`JWT_SECRET` ≥ 32 chars, `PASSWORD_ENCODER_ID`, `APP_ADMIN_USER/_PASSWORD`, `PROMETHEUS_SCRAPE_USER/_PASSWORD`) — no defaults on purpose, the backend refuses to start without them (ADR-0025). Test-only values live in `src/test/resources/application-test.properties`. `./mvnw test` does not — every database-touching test spins up its own Testcontainers `postgres:16` (see ADR-0009/0010). `spring.jpa.hibernate.ddl-auto=validate` — Flyway (`src/main/resources/db/migration/`) is the schema authority, see ADR-0006.

**Frontend** (from `apps/frontend/`, outside Docker):
```bash
npm run dev / build / lint / preview
```

## Architecture notes

- **Monorepo layout**: `apps/*` are independent, self-contained projects (own Dockerfile, own dependency manifest); `infra/docker` is the single source of truth for how services are wired (ports, env, healthchecks, depends_on). Base `compose.yml` holds shared config; `compose.dev.yml`/`compose.prod.yml` overlay build context/Dockerfile, ports, and dev-only bind mounts.
- **Backend**: standard Spring Boot layout, package `com.devops_platform.backend`. `webmvc`, `data-jpa`, `validation`, `actuator`, Flyway, MapStruct, Testcontainers (test scope), Postgres driver wired. Business modules live in their own package-by-feature directory (e.g. `environment/`, see ADR-0005); cross-cutting exception base classes and the global `ProblemDetail` handler live in `common/` (ADR-0008), reused by every module.
- **Dev vs prod containers differ structurally, not just by flag**: dev bind-mounts source and runs the build tool directly for hot reload; prod does a multi-stage build producing an immutable jar / static nginx bundle. A build/start change may need updating in both `Dockerfile` and `Dockerfile.dev`. Prod images additionally run non-root (backend) and use pinned base-image versions everywhere (see ADR-0012); dev images intentionally keep running as root (bind-mounted source, no UID friction, no real security benefit for local-only ephemeral containers).

## Conventions

- **Commits**: descriptive, imperative mood, explain *why* not just what.
- **Secrets**: never commit `.env.dev`, `.env.prod`, or any secret — only `.env.example` (dummy values, kept in sync with required keys).
- **Domain modules**: a business module = entity + repository + service + controller + DTO + validation + Flyway migration, package-by-feature (ADR-0005). `Environment` is the first one built this way (ADRs 0005-0010) — keep later modules (`Application`, `Deployment`, ...) consistent with it: reuse `common/NotFoundException`/`ConflictException` and `GlobalExceptionHandler` rather than reinventing error handling per module.
- **Language**: all code, comments, commit messages, and documentation in this repo are written in English.

## Documentation of Decisions 
Any fundamental technical decision (choice of library, architectural pattern, significant trade-off) must be documented in docs/DECISIONS/ following the format specified in docs/DECISIONS/0000-template.md. Numbered format: 000X-short-title.md

## Learning mode — for every new concept or pattern

When a task introduces something I don't master yet
(new technology, new pattern, new part of the business domain):

1. Don't implement directly. First:
   - Name the key concept to understand
   - Ask 1-2 questions that guide me toward the solution, without
     giving it away (e.g. "what should happen if validation fails,
     in your opinion?")
   - Point to where to look (official docs, an existing project file
     that illustrates a similar pattern) — never copy the answer from
     that source for me

2. I attempt an implementation. If I'm stuck after a genuine attempt:
   - Level 1 hint: rephrase the question more precisely
   - Level 2 hint (if I ask again): point to the relevant area of the
     code or concept without giving the syntax/solution
   - Never provide the solution code before I've proposed something

3. Once I've written code: ask me to explain my reasoning before
   reviewing it — not just check whether "it works."

4. Explicit exception: if I say "implement this directly, I just want
   to move forward on this specific point," do that without challenge —
   I need to be able to disable the mode temporarily without removing
   it from the file.

5. Don't trigger this mode on repetitive or already-mastered work
   (boilerplate, patterns already seen 3 times in the project) — only
   on what's new to me.

## Git workflow

Trunk-based (GitHub Flow), even solo — the discipline matters for CI
and for good habits, not just team size.

- `main` is always stable and deployable. Never commit directly to it.
- Before any new feature/fix/chore: branch from an up-to-date `main`.
  Naming mirrors existing commit prefixes: `feature/<slug>`, `fix/<slug>`,
  `chore/<slug>`, `docs/<slug>`.
- Work on the branch with the usual atomic, descriptive commits (see
  Commits above).
- Integrate back via a pull request into `main`, even solo — not a direct
  local merge. Squash-merge by default; use a rebase-merge only when the
  branch's individual commits are worth preserving (regular merge
  commits are rejected — `main` requires a linear history).
- Delete the branch after merge.
- `git push` still always requires explicit confirmation first (see
  Security and permissions).
- GitHub branch protection is enabled on `main` (classic protection,
  Settings → Branches): PR required (0 approvals — solo), the 4 CI jobs
  required (`backend`, `frontend`, `secret-scan`, `container-scan`),
  branch must be up to date, linear history, enforced for admins, no
  force-push or deletion. A new CI job must be added to the required
  checks there, or it won't block merges.

## Security and permissions

- Never read or display the contents of `.env.dev`, `.env.prod`, or any file containing secrets.
- `git commit`: freely, after each completed logical step.
- `git push`: always ask for explicit confirmation first, even in auto-accept mode.
- Never run commands that touch paths outside the project directory.

## Verification after changes

Type checks and unit tests don't confirm the stack actually boots — verify with:
1. `make dev-up` then `make dev-ps` — everything up and healthy.
2. Backend: `./mvnw test`.
3. Frontend: `npm run lint` / `npm run build`.
4. Confirm `/actuator/health` returns `200`.
