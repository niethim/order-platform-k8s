#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KIND_CONFIG="${SCRIPT_DIR}/kind-config.yaml"
CLUSTER_NAME="${CLUSTER_NAME:-order-platform-k8s}"

# Auto-load .env if present (checks gitops/bootstrap/.env first, then repo root .env)
ENV_FILE="${ENV_FILE:-}"
if [[ -z "${ENV_FILE}" ]]; then
  if [[ -f "${SCRIPT_DIR}/.env" ]]; then
    ENV_FILE="${SCRIPT_DIR}/.env"
  elif [[ -f "${SCRIPT_DIR}/../../.env" ]]; then
    ENV_FILE="${SCRIPT_DIR}/../../.env"
  fi
fi

if [[ -n "${ENV_FILE}" && -f "${ENV_FILE}" ]]; then
  echo "[bootstrap] Loading environment variables from ${ENV_FILE}..."
  set -a
  # shellcheck disable=SC1090
  source "${ENV_FILE}"
  set +a
fi

# GitHub target repository (niethim/order-platform-k8s)
GITHUB_OWNER="${GITHUB_OWNER:-niethim}"
GITHUB_REPO="${GITHUB_REPO:-order-platform-k8s}"
GITHUB_BRANCH="${GITHUB_BRANCH:-main}"
FLUX_PATH="${FLUX_PATH:-gitops/clusters/local}"
REGISTRY_SERVER="${REGISTRY_SERVER:-ghcr.io}"

APP_NAMESPACES=("staging" "prod")
INFRA_NAMESPACES=("kafka" "monitoring")

log() { echo "[bootstrap] $*"; }
warn() { echo "[bootstrap][WARN] $*" >&2; }
err() { echo "[bootstrap][ERROR] $*" >&2; exit 1; }

for tool in kind kubectl flux; do
  command -v "${tool}" >/dev/null 2>&1 || err "Required tool '${tool}' is not installed."
done

if [[ "${GITHUB_OWNER}/${GITHUB_REPO}" != "niethim/order-platform-k8s" ]]; then
  warn "Bootstrapping custom target '${GITHUB_OWNER}/${GITHUB_REPO}' instead of 'niethim/order-platform-k8s'."
fi

# Check rootless Podman / kind inotify limits
if [[ -r /proc/sys/fs/inotify/max_user_instances ]]; then
  max_instances=$(cat /proc/sys/fs/inotify/max_user_instances)
  if (( max_instances < 1024 )); then
    warn "fs.inotify.max_user_instances=${max_instances} (< 1024); kube-proxy may fail under kind. Raise via sysctl."
  fi
fi
if [[ -r /proc/sys/fs/inotify/max_user_watches ]]; then
  max_watches=$(cat /proc/sys/fs/inotify/max_user_watches)
  if (( max_watches < 524288 )); then
    warn "fs.inotify.max_user_watches=${max_watches} (< 524288); consider raising via sysctl."
  fi
fi

# Validate required app & DB secrets
for var in JWT_SECRET ORDER_DB_PASSWORD INVENTORY_DB_PASSWORD; do
  if [[ -z "${!var:-}" ]]; then
    err "Required environment variable '${var}' is empty or unset."
  fi
done

jwt_bytes=$(printf '%s' "${JWT_SECRET}" | wc -c)
if (( jwt_bytes < 32 )); then
  err "JWT_SECRET must be at least 32 UTF-8 bytes (got ${jwt_bytes})."
fi

# 1. Create kind cluster if it does not exist
if kind get clusters 2>/dev/null | grep -qx "${CLUSTER_NAME}"; then
  log "Cluster '${CLUSTER_NAME}' already exists, skipping creation."
else
  log "Creating kind cluster '${CLUSTER_NAME}' from ${KIND_CONFIG}..."
  kind create cluster --name "${CLUSTER_NAME}" --config "${KIND_CONFIG}"
fi

kind export kubeconfig --name "${CLUSTER_NAME}"
kubectl wait --for=condition=Ready node --all --timeout=120s

# 2. Create namespaces (idempotent)
for ns in "${APP_NAMESPACES[@]}" "${INFRA_NAMESPACES[@]}"; do
  kubectl create namespace "${ns}" --dry-run=client -o yaml | kubectl apply -f -
done

# 3. Create Secrets per environment (staging, prod) - never committed to Git.
create_secret_if_missing() {
  local ns="$1"
  local name="$2"
  shift 2
  if kubectl get secret "${name}" -n "${ns}" >/dev/null 2>&1; then
    log "Secret '${name}' in namespace '${ns}' already exists, keeping existing."
  else
    log "Creating secret '${name}' in namespace '${ns}'..."
    kubectl create secret "$@" -n "${ns}"
  fi
}

for ns in "${APP_NAMESPACES[@]}"; do
  create_secret_if_missing "${ns}" "jwt-secret" \
    generic "jwt-secret" \
    --from-literal="JWT_SECRET=${JWT_SECRET}"

  create_secret_if_missing "${ns}" "order-db-secret" \
    generic "order-db-secret" \
    --from-literal="POSTGRES_USER=order_svc" \
    --from-literal="POSTGRES_PASSWORD=${ORDER_DB_PASSWORD}" \
    --from-literal="POSTGRES_DB=orders_db"

  create_secret_if_missing "${ns}" "inventory-db-secret" \
    generic "inventory-db-secret" \
    --from-literal="POSTGRES_USER=inventory_svc" \
    --from-literal="POSTGRES_PASSWORD=${INVENTORY_DB_PASSWORD}" \
    --from-literal="POSTGRES_DB=inventory_db"

  ghcr_user="${GHCR_USER:-${GITHUB_OWNER}}"
  ghcr_token="${GHCR_TOKEN:-${GITHUB_TOKEN:-}}"
  if [[ -n "${ghcr_user}" && -n "${ghcr_token}" ]]; then
    kubectl create secret docker-registry ghcr-registry \
      -n "${ns}" \
      --docker-server="${REGISTRY_SERVER}" \
      --docker-username="${ghcr_user}" \
      --docker-password="${ghcr_token}" \
      --dry-run=client -o yaml | kubectl apply -f -
    log "Updated imagePullSecret 'ghcr-registry' in namespace '${ns}'."
  else
    warn "GHCR_USER / GHCR_TOKEN not set — skipping 'ghcr-registry' in '${ns}'."
  fi
done

# 4. Run flux bootstrap github
if [[ -n "${GITHUB_TOKEN:-}" ]]; then
  log "Running flux bootstrap github (${GITHUB_OWNER}/${GITHUB_REPO} @ ${GITHUB_BRANCH}, path ${FLUX_PATH})..."
  flux bootstrap github \
    --owner="${GITHUB_OWNER}" \
    --repository="${GITHUB_REPO}" \
    --branch="${GITHUB_BRANCH}" \
    --path="${FLUX_PATH}" \
    --token-auth
  log "Done! Run 'git pull' to fetch ${FLUX_PATH}/flux-system/."
else
  warn "GITHUB_TOKEN not set — skipping 'flux bootstrap github'."
fi

# 5. Summary of resources across all project namespaces
for ns in flux-system "${INFRA_NAMESPACES[@]}" "${APP_NAMESPACES[@]}"; do
  log "=== Resources in namespace: ${ns} ==="
  kubectl get all -n "${ns}"
done
