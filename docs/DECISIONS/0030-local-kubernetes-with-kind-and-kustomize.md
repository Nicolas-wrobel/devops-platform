# ADR-0030 : Local Kubernetes with kind and plain Kustomize manifests

## Status
Accepted

## Date
2026-12-22

## Context
Roadmap step 10 is Kubernetes: run the platform as Kubernetes workloads
(ConfigMaps/Secrets, health probes, persistent storage) instead of only
Docker Compose. The previous PRs prepared the backend for several replicas
(SKIP LOCKED completion job — ADR-0027, DB-enforced single running
deployment — ADR-0026, fail-fast secrets — ADR-0025, structured logs —
ADR-0029). Constraints: the project is being wrapped up, it must stay
runnable by anyone on a laptop with one command, and there is no cloud
budget.

## Options Under Consideration
- **Local cluster: kind vs. minikube vs. k3d** — kind runs nodes as Docker
  containers (already a prerequisite), starts in ~30s, is what many
  projects use in CI, and loads local images without a registry
  (`kind load docker-image`). minikube is heavier (VM or driver choice);
  k3d is similar to kind but uses k3s, slightly further from upstream.
- **Packaging: plain manifests + Kustomize vs. Helm** — Helm brings
  templating, releases and rollbacks, worth it for a chart shared across
  many environments or consumers. Here there is one environment and no
  consumer: Kustomize (built into `kubectl`) keeps manifests as readable
  YAML and still provides generated ConfigMaps/Secrets with content hashes.
- **Images: local build + kind load vs. publishing to GHCR from CI** — a
  registry is required for any real cluster, but adds a CI job, image
  tagging/versioning and auth. Out of scope for a local target.
- **Observability in the cluster** — moving Prometheus/Grafana in would
  require Kubernetes service discovery: with 2 replicas behind one
  Service, a static `backend:8080` target would hit a random pod on each
  scrape and mix two processes' counters.

## Decision
- **kind** cluster (`infra/k8s/kind-config.yaml`), one node, frontend
  NodePort mapped to `localhost:8081`.
- **Plain manifests + Kustomize** (`infra/k8s/`): `db` StatefulSet with a
  PVC, `backend` Deployment with **2 replicas**, `frontend` Deployment.
  ConfigMap and Secret come from Kustomize generators — the hash suffix
  makes a config change roll the pods. The Secret is generated from a
  gitignored `secrets.env` (same model as `infra/docker/.env.*`, ADR-0003).
- **Images built locally** with the production Dockerfiles and loaded into
  kind by `scripts/k8s-local.sh` (`make k8s-up` / `k8s-down` /
  `k8s-status`). Applied with server-side apply.
- **Prometheus/Grafana stay in the compose stack.** No Helm, no Ingress, no
  registry, no dev/prod overlays.

Backend changes the cluster required:
- Liveness/readiness groups enabled and permitted without auth (they were
  401 behind the JWT chain). Liveness excludes the DB (a DB outage must not
  restart every pod), readiness includes it (pods leave the Service while
  the DB is unreachable).
- Demo-data seeding serialized with a Postgres advisory lock: two replicas
  booting on an empty DB both inserted, and one crashed on unique
  constraints.
- Numeric `USER 10001` in the backend image, so `runAsNonRoot` can be
  verified; the container also runs with a read-only root filesystem, no
  capabilities, and an `emptyDir` on `/tmp`.
- An init container waits for Postgres (Kubernetes has no `depends_on`).

## Consequences
- `make k8s-up` reproduces a multi-replica deployment locally in ~2-3
  minutes, and the multi-replica guarantees can be exercised for real
  (delete a backend pod under load, delete the DB pod — see
  DEVELOPMENT.md).
- Not deployable to a real cluster as-is: needs a registry (images are
  `:local`), an Ingress with TLS, a managed or replicated database, real
  secret management (Sealed Secrets / External Secrets) and per-environment
  overlays. Helm can be revisited if several environments appear.
- No metrics from the cluster until Prometheus uses Kubernetes service
  discovery (or the Prometheus Operator / ServiceMonitor).
- The frontend still runs the stock nginx image as root (port 80); moving
  to `nginx-unprivileged` (port 8080) would allow `runAsNonRoot` there too.
