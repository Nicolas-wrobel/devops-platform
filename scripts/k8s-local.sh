#!/usr/bin/env bash
# Local Kubernetes stack on kind (ADR-0030). Usage:
#   scripts/k8s-local.sh up      # create cluster, build + load images, apply, wait
#   scripts/k8s-local.sh down    # delete the cluster (and its database volume)
#   scripts/k8s-local.sh status  # pods / services / PVCs
#
# The cluster's kubeconfig is kept inside the repo (infra/k8s/.kubeconfig,
# gitignored) instead of being merged into ~/.kube/config, so every kubectl
# call here can only ever target this throwaway cluster. For manual use:
#   export KUBECONFIG="$PWD/infra/k8s/.kubeconfig"
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
K8S_DIR="${ROOT_DIR}/infra/k8s"
CLUSTER_NAME="devops-platform"
NAMESPACE="devops-platform"
export KUBECONFIG="${K8S_DIR}/.kubeconfig"

BACKEND_IMAGE="devops-platform-backend:local"
FRONTEND_IMAGE="devops-platform-frontend:local"

require() {
  command -v "$1" >/dev/null 2>&1 || { echo "error: '$1' is not installed (see docs/DEVELOPMENT.md)" >&2; exit 1; }
}

cluster_exists() {
  kind get clusters 2>/dev/null | grep -qx "${CLUSTER_NAME}"
}

up() {
  require docker
  require kind
  require kubectl

  if [[ ! -f "${K8S_DIR}/secrets.env" ]]; then
    echo "error: ${K8S_DIR}/secrets.env is missing — copy secrets.env.example and fill in real values" >&2
    exit 1
  fi

  if cluster_exists; then
    echo "==> Cluster '${CLUSTER_NAME}' already exists, reusing it"
    kind export kubeconfig --name "${CLUSTER_NAME}" --kubeconfig "${KUBECONFIG}" >/dev/null
  else
    echo "==> Creating kind cluster '${CLUSTER_NAME}'"
    kind create cluster --config "${K8S_DIR}/kind-config.yaml" --kubeconfig "${KUBECONFIG}"
  fi

  echo "==> Building images (same production Dockerfiles as compose.prod.yml)"
  docker build -t "${BACKEND_IMAGE}" "${ROOT_DIR}/apps/backend"
  docker build -t "${FRONTEND_IMAGE}" "${ROOT_DIR}/apps/frontend"

  # No registry: copy the images straight into the kind node's containerd.
  echo "==> Loading images into the cluster"
  kind load docker-image --name "${CLUSTER_NAME}" "${BACKEND_IMAGE}" "${FRONTEND_IMAGE}"

  local already_deployed=false
  if kubectl -n "${NAMESPACE}" get deployment/backend >/dev/null 2>&1; then
    already_deployed=true
  fi

  # Server-side apply: the API server diffs actual field values. Client-side
  # apply diffs against an annotation instead, and reports Secrets (Kustomize
  # line-wraps long base64 values) and the StatefulSet (server-added
  # defaults) as "configured" on every run although nothing changed.
  # --force-conflicts: the manifests are the source of truth — take over
  # fields last set by another manager (a manual `kubectl scale`, or a
  # previous client-side apply).
  echo "==> Applying manifests"
  kubectl apply --server-side --force-conflicts -k "${K8S_DIR}"

  # Same tag rebuilt => same Pod spec => Kubernetes wouldn't notice the new
  # image. On a re-run, restart explicitly so the fresh build is used (not
  # needed on first deploy: the pods are brand new).
  if [[ "${already_deployed}" == true ]]; then
    kubectl -n "${NAMESPACE}" rollout restart deployment/backend deployment/frontend
  fi

  echo "==> Waiting for rollouts"
  kubectl -n "${NAMESPACE}" rollout status statefulset/db --timeout=180s
  kubectl -n "${NAMESPACE}" rollout status deployment/backend --timeout=300s
  kubectl -n "${NAMESPACE}" rollout status deployment/frontend --timeout=120s

  status
  echo
  echo "Frontend: http://localhost:8081"
  echo "kubectl:  export KUBECONFIG=\"${KUBECONFIG}\""
}

down() {
  require kind
  if cluster_exists; then
    kind delete cluster --name "${CLUSTER_NAME}" --kubeconfig "${KUBECONFIG}"
  else
    echo "Cluster '${CLUSTER_NAME}' does not exist"
  fi
  rm -f "${KUBECONFIG}"
}

status() {
  require kubectl
  kubectl -n "${NAMESPACE}" get pods,services,pvc -o wide
}

case "${1:-}" in
  up) up ;;
  down) down ;;
  status) status ;;
  *) echo "usage: $0 {up|down|status}" >&2; exit 1 ;;
esac
