# Sovereign Rescue Disruption Scenario Engine

A focused Java 21 business-logic module for logical disruption projection plus tightly guarded, reversible Kubernetes recovery exercises. It does not make an overall sovereign recoverability decision.

## Build and run

Requirements: JDK 21 and Maven 3.9+.

```powershell
mvn clean package

java -jar target\scenario-engine-0.1.0-all.jar validate `
  --graph samples\graphs\orders-baseline.yaml `
  --policy samples\policies\strict-sovereign.yaml `
  --scenario samples\scenarios\external-isolation.yaml

java -jar target\scenario-engine-0.1.0-all.jar catalog

New-Item -ItemType Directory -Force reports | Out-Null
java -jar target\scenario-engine-0.1.0-all.jar simulate `
  --graph samples\graphs\orders-remediated.yaml `
  --policy samples\policies\strict-sovereign.yaml `
  --scenario-id registry-outage `
  --output reports\registry-outage.json
```

Use exactly one of `--scenario <yaml-or-json-file>` or `--scenario-id <built-in-id>`. `catalog` lists IDs and names; `catalog --output <file>` exports the full catalog as JSON.

Exit codes are `0` for a completed logical disruption, `2` for invalid input, `3` when applicability, policy, or adapter safety prevents execution, and `4` for an unexpected runtime failure. A rejected simulation still writes its result when input validation succeeds.

## Architecture

| Module | Responsibility |
|---|---|
| `model` | Immutable graph, policy, scenario, projection, safety, cleanup, audit, and result records |
| `io` | Strict YAML/JSON mapping with unknown-field rejection |
| `validation` | Duplicate/reference checks and actionable graph, policy, and scenario errors |
| `scenario` | 26 built-in scenario definitions |
| `engine` | Target selection, immutable projection, impact propagation, fallbacks, and orchestration |
| `policy` | Deterministic policy and execution-safety checks |
| `execution` | Guarded adapter lifecycle, timeout, rollback, and audit events |
| `cli` | `validate`, `catalog`, and `simulate` commands |

## Inputs

All documents currently use `schemaVersion: "1.0"`.

Graph nodes model services, compute, datastores, identity, operators, registries, package feeds, secrets/keys, backups, monitoring, DNS/network, certificates, external APIs, and custom dependencies. Nodes include boundary location, criticality, approval, capabilities, metadata, and optional adapter binding. Edges include relationship type, critical phases (`RUN`, `OBSERVE`, `REBUILD`, `RECOVER`, `PATCH`), boundary crossing, required/optional behavior, fallback, and metadata.

Scenario selectors match node IDs/types, edge IDs, boundary locations, capability, or metadata. Actions cover node/edge outage, external network loss, operator/identity/registry/feed/monitoring loss, region/zone outage, degradation, and custom logical targets.

Policies define deterministic checks. Execution constraints reject a scenario before adapter execution; non-constraint checks are reported as policy violations but do not block a logical run.

Supported policy checks:

- `ALLOWED_ACTION_TYPES` with `allowedActionTypes`
- `ALLOWED_SCENARIO_IDS` with `allowedScenarioIds`
- `TARGETS_APPROVED` for directly selected node targets
- `TARGET_BOUNDARIES` with `allowedBoundaries` for directly selected node targets
- `NO_PROHIBITED_CROSS_BOUNDARY`
- `APPROVED_LOCAL_ARTIFACTS`
- `AUTHORIZED_LOCAL_OPERATOR`
- `LOCAL_IDENTITY`
- `SECRETS_KEYS_AVAILABLE`
- `BACKUP_AVAILABLE`
- `LOCAL_TELEMETRY`
- `SIGNED_ARTIFACTS`
- `CUSTOM_METADATA` with `metadataKey` and `expectedValue`

## Disruption result

`DisruptionResult` contains:

- run, graph, policy, and scenario identifiers;
- applicability and aggregate selected node/edge targets;
- each applied action with its selected targets;
- unavailable/degraded nodes and unavailable edges;
- a summary separating direct targets, transitive impact, affected services, and observed fallbacks;
- per-phase affected nodes, broken dependencies, fallbacks, and failure chains;
- policy checks, eligibility, and violations;
- declared cleanup metadata and rollback outcome;
- adapter lifecycle and safety audit events.

## Scenario catalog

The 26 scenarios cover boundary isolation; artifact supply; operator, identity, and telemetry loss; DNS and latency degradation; service, process, zone, and region loss; datastore and backup disruption; secrets and certificates; external APIs; internal connections; and compound patch, supply-chain, data, and security failures.

Every built-in has a same-ID editable YAML file under `samples\scenarios`.

## Guarded Kubernetes execution

The maintained official `io.kubernetes:client-java` library is used through typed
`CoreV1Api`, `AppsV1Api`, and `NetworkingV1Api` operations. Live scenarios are
separate from the logical catalog under `samples\live-scenarios`.

`plan` performs typed preflight and writes a dry-run plan. `run` additionally
requires `--approval LIVE_GUARDED`. Both commands require the exact configured
subscription, tenant, recovery-cluster ARM resource ID, and `sr-recovery`
namespace. The adapter rejects unbound resources, cluster-scoped resources,
selectors, arbitrary parameters, original/prod-like targets, and all resources
outside this allowlist.

The Java client also pins the verified recovery API host
`aks-sr-recovery-dns-krd6chd9.hcp.swedencentral.azmk8s.io` and reads the
namespaced `sovereign-rescue-target-identity` ConfigMap before every operation.
The PowerShell runner supplies a short-lived token for the namespace-scoped
`sovereign-recovery-operator` ServiceAccount, so the API server enforces a
least-privilege backstop in addition to application checks.

Supported operations are deliberately finite:

- delete one named controller-owned Pod and verify a ready controller replacement;
- scale one named Deployment to zero, preserving and restoring its replicas;
- remove and restore one named dependency allow NetworkPolicy;
- remove and restore one named DNS/egress allow NetworkPolicy.

The sample graph uses stable deployed names for Deployment `orders-api` and
NetworkPolicies `allow-orders-dependencies` and `allow-orders-dns-egress`.
Deployment-generated Pod and ReplicaSet names are not stable; before using the Pod scenario, generate its
strict Pod/controller binding from the current recovery Deployment. The checked-in
Pod binding is illustrative and is rejected by preflight if it does not exactly
match a live controller-owned Pod.

Impact is verified before rollback. Rollback runs after successful live impact
verification and after mutation failures, timeouts, or interruption; recovery is
then verified. Rollback is idempotent and refuses to overwrite concurrent changes.
Deployment and Pod operations verify observed workload state. NetworkPolicy
operations verify exact policy-object removal/restoration; the AKS workflow also
requires an enforcing network-policy provider but does not claim that object
state alone is an application traffic probe. Latency and unmapped actions return
structured `UNSUPPORTED`.

## Safety

- Every catalog scenario remains `LOGICAL_ONLY`; guarded samples are not catalog entries.
- `simulate --live` remains rejected; live mutation is available only through `run`.
- The graph is immutable; disruptions exist only in a projection.
- `ScenarioActionAdapter` separates preflight, execution, verification, and rollback.
- Live execution requires `LIVE_GUARDED`, explicit approval, and the exact allowlist.
- Dry-run never invokes a live-capable adapter's execute method.
- Adapter operations are timed and structured audit details are secret-redacted.

## Samples

`orders-baseline.yaml` includes hidden public registry, external operator, and external monitoring dependencies. `orders-remediated.yaml` uses approved local dependencies. These variants demonstrate how the same disruption selects different targets and produces different policy violations without claiming whether the application is globally recoverable.

## Limitations

- Impact propagation is dependency-graph logic, not capacity, timing, or application behavior modeling.
- A declared fallback is reported as available based on projected graph state; no failover is executed.
- Preconditions and success criteria are retained as scenario declarations, not autonomously proven.
- This version has no discovery service, persistent run store, or UI.
