#!/usr/bin/env bash
# ===========================================================================
# Local demo: stand up the sovereign boundary on kind and prove the loop.
#
#   ./scripts/local-up.sh
#
# Creates a kind cluster with Calico so NetworkPolicy is actually enforced,
# runs a local registry to stand in for the sovereign ACR, builds both image
# variants, and deploys the baseline.
# ===========================================================================
set -euo pipefail

CLUSTER="${CLUSTER:-sovereign-rescue}"
REGISTRY_NAME="${REGISTRY_NAME:-sovereign-registry}"
REGISTRY_PORT="${REGISTRY_PORT:-5000}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

log() { printf '\033[36m[sovereign-rescue]\033[0m %s\n' "$*"; }

for tool in kind kubectl docker; do
  command -v "$tool" >/dev/null || { echo "missing required tool: $tool" >&2; exit 1; }
done

# --- the in-boundary registry ---------------------------------------------
if [ "$(docker inspect -f '{{.State.Running}}' "$REGISTRY_NAME" 2>/dev/null || echo false)" != "true" ]; then
  log "starting the sovereign registry on :$REGISTRY_PORT"
  docker run -d --restart=always -p "127.0.0.1:${REGISTRY_PORT}:5000" --name "$REGISTRY_NAME" registry:2
fi

# --- the cluster -----------------------------------------------------------
if ! kind get clusters 2>/dev/null | grep -qx "$CLUSTER"; then
  log "creating kind cluster '$CLUSTER' with the default CNI disabled"
  cat <<EOF | kind create cluster --name "$CLUSTER" --config=-
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
networking:
  disableDefaultCNI: true
  podSubnet: "192.168.0.0/16"
nodes:
  - role: control-plane
  - role: worker
  - role: worker
containerdConfigPatches:
  - |-
    [plugins."io.containerd.grpc.v1.cri".registry.mirrors."localhost:${REGISTRY_PORT}"]
      endpoint = ["http://${REGISTRY_NAME}:5000"]
EOF

  log "installing Calico so NetworkPolicy is enforced"
  kubectl apply -f https://raw.githubusercontent.com/projectcalico/calico/v3.28.0/manifests/calico.yaml
  kubectl -n kube-system rollout status daemonset/calico-node --timeout=300s
fi

docker network connect kind "$REGISTRY_NAME" 2>/dev/null || true

# --- images ----------------------------------------------------------------
log "building the baseline image (external supply chain)"
docker build -t "localhost:${REGISTRY_PORT}/orders-api:baseline" \
  --build-arg IMAGE_REFERENCE="docker.io/sovereignrescue/orders-api:baseline" \
  -f "$ROOT/app/orders-api/Dockerfile" "$ROOT/app/orders-api"

log "building the sovereign image (in-boundary supply chain)"
docker tag "localhost:${REGISTRY_PORT}/orders-api:baseline" "localhost:${REGISTRY_PORT}/orders-api:sovereign"
docker push "localhost:${REGISTRY_PORT}/orders-api:sovereign"

# --- deploy the baseline ---------------------------------------------------
log "deploying the baseline configuration"
kubectl apply -f "$ROOT/k8s/base/"

# Point the baseline at a public-looking reference so Scenario 1 can break it.
kubectl -n sovereign set image deployment/orders-api \
  orders-api="localhost:${REGISTRY_PORT}/orders-api:baseline"

kubectl -n sovereign rollout status deployment/orders-api --timeout=300s

log "baseline is up. Port-forwarding on :8080"
log "  kubectl -n sovereign port-forward svc/orders-api 8080:80"
log ""
log "next: ./scripts/run-scenario.sh 01-external-isolation-redeploy"
