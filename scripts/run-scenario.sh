#!/usr/bin/env bash
# ===========================================================================
# Scenario runner (reference implementation).
#
#   ./scripts/run-scenario.sh 01-external-isolation-redeploy
#
# This is the thin bash version of the state machine the Java engine will own.
# It exists so the workload repo is independently demonstrable, and so the
# Java team has a concrete, working reference for the adapter contract.
#
# State machine:
#   VALIDATING -> APPLYING_DISRUPTION -> ATTEMPTING_RECOVERY
#             -> COLLECTING_EVIDENCE -> CLEANING_UP -> EVALUATING
#
# Cleanup is guaranteed via trap. That is non-negotiable: a failure injector
# must be safer than the failure it tests.
# ===========================================================================
set -uo pipefail

SCENARIO="${1:-01-external-isolation-redeploy}"
NS="${NS:-sovereign}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN_ID="RUN-$(date +%Y%m%d-%H%M%S)"
OUT="$ROOT/runs/$RUN_ID"
RTO_SECONDS="${RTO_SECONDS:-300}"

mkdir -p "$OUT"

log()  { printf '\033[36m[%s]\033[0m %s\n' "$(date -u +%H:%M:%S)" "$*" | tee -a "$OUT/timeline.log"; }
fail() { printf '\033[31m[%s] %s\033[0m\n' "$(date -u +%H:%M:%S)" "$*" | tee -a "$OUT/timeline.log"; }

api() {
  kubectl -n "$NS" exec deploy/orders-api -- \
    wget -qO- --timeout=5 "http://127.0.0.1:8080$1" 2>/dev/null || echo '{}'
}

cleanup() {
  log "CLEANING_UP"
  kubectl -n "$NS" delete networkpolicy deny-external-egress --ignore-not-found >/dev/null 2>&1
  kubectl -n "$NS" delete networkpolicy block-external-telemetry --ignore-not-found >/dev/null 2>&1
  kubectl apply -f "$ROOT/k8s/base/10-operators-rbac.yaml" >/dev/null 2>&1
  kubectl -n "$NS" rollout undo deployment/orders-api >/dev/null 2>&1 || true
  kubectl -n "$NS" rollout status deployment/orders-api --timeout=180s >/dev/null 2>&1 || true
  log "cleanup complete; baseline restored"
}
trap cleanup EXIT INT TERM

# ---------------------------------------------------------------- VALIDATING
log "VALIDATING scenario=$SCENARIO run=$RUN_ID"

kubectl -n "$NS" get deployment orders-api >/dev/null || { fail "target not found"; exit 1; }
kubectl -n "$NS" rollout status deployment/orders-api --timeout=120s >/dev/null \
  || { fail "preflight failed: baseline is not healthy"; exit 1; }

log "capturing baseline evidence"
api /dependencies            > "$OUT/baseline-dependencies.json"
api /recovery/provenance     > "$OUT/baseline-provenance.json"
api /recovery/residency      > "$OUT/baseline-residency.json"
kubectl -n "$NS" get deployment orders-api -o yaml > "$OUT/baseline-deployment.yaml"
kubectl -n "$NS" get role,rolebinding -o yaml       > "$OUT/baseline-rbac.yaml"

# ------------------------------------------------------- APPLYING_DISRUPTION
log "APPLYING_DISRUPTION"
case "$SCENARIO" in
  01-external-isolation-redeploy)
    kubectl apply -f "$ROOT/k8s/disruption/netpol-deny-external-egress.yaml"
    sleep 5
    log "forcing a clean redeploy (imagePullPolicy=Always defeats the node cache)"
    kubectl -n "$NS" rollout restart deployment/orders-api
    ;;
  02-external-operator-unavailable)
    kubectl -n "$NS" delete rolebinding external-operator-recovery --ignore-not-found
    ;;
  03-external-monitoring-unavailable)
    kubectl apply -f "$ROOT/k8s/disruption/netpol-block-external-telemetry.yaml"
    sleep 5
    ;;
  *)
    fail "unknown scenario: $SCENARIO"; exit 1 ;;
esac

# ------------------------------------------------------- ATTEMPTING_RECOVERY
log "ATTEMPTING_RECOVERY (RTO ${RTO_SECONDS}s)"
START=$(date +%s)
RECOVERED=false

if [ "$SCENARIO" = "02-external-operator-unavailable" ]; then
  DECISION=$(kubectl auth can-i patch deployments/orders-api -n "$NS" \
    --as="system:serviceaccount:${NS}:sovereign-operator" 2>&1 || true)
  echo "{\"requirementId\":\"OPERATOR-LOCAL-01\",\"decision\":\"$DECISION\"}" \
    > "$OUT/authorization-decision.json"
  log "local operator authorization decision: $DECISION"
  [ "$DECISION" = "yes" ] && RECOVERED=true
else
  if kubectl -n "$NS" rollout status deployment/orders-api --timeout="${RTO_SECONDS}s" >/dev/null 2>&1; then
    RECOVERED=true
  fi
fi

ELAPSED=$(( $(date +%s) - START ))
log "recovery attempt finished after ${ELAPSED}s (recovered=$RECOVERED)"

# --------------------------------------------------------- COLLECTING_EVIDENCE
log "COLLECTING_EVIDENCE"
kubectl -n "$NS" get events --sort-by=.lastTimestamp > "$OUT/events.txt" 2>&1
kubectl -n "$NS" get pods -o wide                    > "$OUT/pods.txt" 2>&1
kubectl -n "$NS" describe deployment orders-api      > "$OUT/deployment-describe.txt" 2>&1
api /dependencies        > "$OUT/disrupted-dependencies.json"
api /recovery/provenance > "$OUT/disrupted-provenance.json"
api /evidence            > "$OUT/evidence-ledger.json"

OBSERVATION="recovered"
if grep -qi 'ImagePullBackOff\|ErrImagePull' "$OUT/events.txt" 2>/dev/null; then
  OBSERVATION="ImagePullBackOff"
  fail "OBSERVED: ImagePullBackOff — the recovery image is not available in-boundary"
fi

# ---------------------------------------------------------------- EVALUATING
VERDICT="SOVEREIGN_RECOVERABLE"
GATES="[]"
if [ "$RECOVERED" != true ]; then
  VERDICT="RECOVERY_BLOCKED"
  GATES='["G4-ARTIFACT-AVAILABILITY"]'
elif [ "$ELAPSED" -gt "$RTO_SECONDS" ]; then
  VERDICT="RECOVERABLE_WITH_CONDITIONS"
  GATES='["RTO-EXCEEDED"]'
fi

cat > "$OUT/run.json" <<EOF
{
  "runId": "$RUN_ID",
  "scenarioId": "$SCENARIO",
  "namespace": "$NS",
  "startedAt": "$(date -u -d "@$START" +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || date -u +%Y-%m-%dT%H:%M:%SZ)",
  "elapsedSeconds": $ELAPSED,
  "rtoSeconds": $RTO_SECONDS,
  "recovered": $RECOVERED,
  "observation": "$OBSERVATION",
  "verdict": "$VERDICT",
  "trippedGates": $GATES,
  "evidenceBundle": "$OUT",
  "cleanupGuaranteed": true
}
EOF

log "EVALUATING -> verdict=$VERDICT"
log "evidence bundle written to $OUT"
cat "$OUT/run.json"
