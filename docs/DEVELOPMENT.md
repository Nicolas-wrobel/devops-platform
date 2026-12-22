# Development

How to run, verify, and work on this repository day to day. For the
architecture behind these commands, see [ARCHITECTURE.md](ARCHITECTURE.md).

------------------------------------------------------------------------

## Commands

Everything runs through `make`, which wraps `scripts/dc-dev.sh` /
`scripts/dc-prod.sh`, which wrap `docker compose` with the right `-f` files
and `--env-file` (see [ADR-0002](DECISIONS/0002-docker-compose-env-split.md)).
Avoid calling `docker compose` directly.

**Dev stack** (hot-reload, source bind-mounted):
```bash
make dev            # build + start, detached
make dev-down / dev-logs / dev-ps / dev-build / dev-restart
```

**Prod-like stack locally** (multi-stage builds):
```bash
make prod
make prod-down / prod-logs / prod-ps / prod-build / prod-restart
```

Local URLs: frontend `:5173` (dev) / `:80` (prod), backend `:8080`,
Postgres `:5432` (dev only — not exposed on the host in prod).

Env vars live in `infra/docker/.env.dev` / `.env.prod` — copy
`infra/docker/.env.example` to get started (see
[ADR-0003](DECISIONS/0003-env-files-strategy.md)). These files are
gitignored — never commit them.

Prometheus's scrape credentials additionally need two file-based secrets
(Prometheus config itself has no env var interpolation): copy each
`infra/docker/secrets/*.example` file to the same name without
`.example`, and fill in the same username/password you set for
`PROMETHEUS_SCRAPE_USER`/`PROMETHEUS_SCRAPE_PASSWORD` in your `.env.*`
file (see [ADR-0017](DECISIONS/0017-jwt-based-authentication-strategy.md)
for the auth model these credentials plug into). Gitignored, same as the
`.env.*` files — keep both copies in sync manually.

**Backend** (from `apps/backend/`, outside Docker):
```bash
./mvnw spring-boot:run
./mvnw test
./mvnw test -Dtest=BackendApplicationTests   # single test class
./mvnw package
```
`./mvnw spring-boot:run` needs `SPRING_DATASOURCE_URL/_USERNAME/_PASSWORD`, a
reachable Postgres (defaults target `localhost:5432`), and the security
settings exported — `JWT_SECRET` (≥ 32 characters), `PASSWORD_ENCODER_ID`,
`APP_ADMIN_USER/_PASSWORD`, `PROMETHEUS_SCRAPE_USER/_PASSWORD`. They have no
defaults on purpose: the backend refuses to start without them (see
[ADR-0025](DECISIONS/0025-fail-fast-secrets-and-property-gated-seeder.md)).
`./mvnw test` does **not**
need any of that — every test that touches a database spins up its own disposable
`postgres:16` container via Testcontainers (see
[ADR-0009](DECISIONS/0009-testcontainers-for-persistence-tests.md) and
[ADR-0010](DECISIONS/0010-shared-testcontainers-base-for-integration-tests.md)),
so `./mvnw test` only needs a local Docker daemon, not a running dev stack.

Schema changes go through Flyway, not `ddl-auto` (see
[ADR-0006](DECISIONS/0006-adopt-flyway-with-first-module.md)): add a new
`V{n}__description.sql` file under
`apps/backend/src/main/resources/db/migration/`, never edit an already-applied
one. Migrations run automatically on backend startup, in Docker or via
`./mvnw spring-boot:run`.

**Manual API testing**: a [Bruno](https://www.usebruno.com/) collection lives in
`apps/backend/bruno/` (git-friendly plain-text requests, no cloud account).
Open the folder in Bruno, then copy
`apps/backend/bruno/environments/local.bru.example` to `local.bru` (same
folder) and fill in the same admin/Prometheus credentials as your
`.env.dev` — `local.bru` is gitignored, same principle as the `.env.*`
files.

**Frontend** (from `apps/frontend/`, outside Docker):
```bash
npm run dev / build / lint / test / preview
```
`npm run test` runs the Vitest suite (`vitest run`, non-watch) — see
[ADR-0023](DECISIONS/0023-frontend-design-system-and-testing.md).

**Note on the dev container's `node_modules`**: `compose.dev.yml` mounts
`apps/frontend` into the container but keeps `node_modules` on a separate
anonymous Docker volume (so the host bind mount doesn't shadow it). That
volume is **not** renewed by a plain `make dev-build` — after adding a new
npm dependency, run `./scripts/dc-dev.sh up -d --force-recreate -V frontend`
to actually pick it up, or the container keeps running against its old,
now-stale `node_modules`.

------------------------------------------------------------------------

## Local Kubernetes (kind)

The same production images, deployed to a local [kind](https://kind.sigs.k8s.io/)
cluster with plain manifests + Kustomize (see
[ADR-0030](DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md)).
Runs alongside the compose stacks (frontend on `localhost:8081`).

**Prerequisites:** Docker, [`kind`](https://kind.sigs.k8s.io/docs/user/quick-start/#installation),
`kubectl` (Kustomize is built in).

```bash
cp infra/k8s/secrets.env.example infra/k8s/secrets.env   # fill in real values (gitignored)
make k8s-up       # create cluster, build + load images, apply, wait for rollouts
make k8s-status   # pods / services / PVCs
make k8s-down     # delete the cluster, including the database volume
```

First `make k8s-up` takes ~2-3 minutes (cluster creation + image builds);
re-running it rebuilds the images and rolls the deployments.

The cluster's kubeconfig is written to `infra/k8s/.kubeconfig` (gitignored),
not merged into `~/.kube/config`, so it can't be confused with another
cluster. For manual `kubectl`:

```bash
export KUBECONFIG="$PWD/infra/k8s/.kubeconfig"
kubectl -n devops-platform get pods
kubectl -n devops-platform logs deploy/backend   # JSON lines (ECS)
```

What runs there: `db` (StatefulSet + 1 Gi PVC), `backend` (Deployment, 2
replicas, liveness/readiness/startup probes, non-root, read-only root
filesystem), `frontend` (Deployment + NodePort). Prometheus/Grafana are
**not** deployed to the cluster — observability stays in the compose stack
(see ADR-0030).

Useful checks that the multi-replica design holds:

- `kubectl -n devops-platform delete pod -l app.kubernetes.io/name=backend --wait=false`
  while using the app — the Service only routes to ready pods, requests
  keep succeeding, and a JWT issued by a deleted pod stays valid
  (stateless auth).
- `kubectl -n devops-platform delete pod db-0` — data created before is
  still there once it's back (PVC); backend pods turn not-ready meanwhile
  (readiness includes the DB) but are not restarted (liveness doesn't).

------------------------------------------------------------------------

## Known follow-ups

-   [ ] Proper CORS configuration — currently side-stepped via the `/api`
    proxy (same-origin from the browser's point of view); revisit if a
    direct cross-origin call ever becomes necessary
-   [x] Verify Docker startup end-to-end — done as part of the `Environment`
    module work (`make dev` + `make dev-ps` all healthy, full CRUD exercised
    with `curl` against the running stack, Flyway migration applied
    automatically)

Out-of-scope items and known limitations are listed in the
[README](../README.md#limitations).

------------------------------------------------------------------------

## Verification after changes

Type checks and unit tests don't confirm the stack actually boots — verify
with:

1. `make dev` then `make dev-ps` — everything up and healthy (`db`,
   `backend`, `frontend`, `prometheus`, `grafana`).
2. Backend: `./mvnw test` (once tests exist for the change).
3. Frontend: `npm run lint` / `npm run test` / `npm run build`.
4. Confirm `curl http://localhost:8080/actuator/health` returns `200` with
   `"status":"UP"`.
5. Confirm Prometheus is scraping the backend: open the UI on
   `${PROMETHEUS_PORT}` → Status → Targets, and check `backend` is `UP`
   (see [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md)).
6. Confirm Grafana can reach Prometheus: log in at `${GRAFANA_PORT}`,
   open the Prometheus data source (Connections → Data sources) and run
   **Save & Test** — should report success (see
   [ADR-0015](DECISIONS/0015-grafana-for-metrics-visualization.md)).

Steps 2 and 3 also run automatically on every push/PR to `main` via
[`.github/workflows/ci.yml`](../.github/workflows/ci.yml) (see
[ADR-0011](DECISIONS/0011-ci-with-github-actions.md)) — steps 1, 4, 5, and
6 stay manual for now.
