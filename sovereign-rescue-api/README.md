# Sovereign Rescue API

Independent Java 21 / Spring Boot 3.3.4 microservice for onboarding **arbitrary Kubernetes workloads** and recording provenance-aware recovery exercises. No dependency on the orders sample, dashboard, or scenario-engine. Existing modules are unchanged.

## Build and run

```powershell
mvn -f app\sovereign-rescue-api\pom.xml test
mvn -f app\sovereign-rescue-api\pom.xml package
java -jar app\sovereign-rescue-api\target\sovereign-rescue-api-1.0.0.jar
```

Defaults: `http://127.0.0.1:8090`, no clusters, no cluster reads, no live mutations, no AI calls. `SERVER_PORT` can override the port. Relative metadata paths resolve against the process working directory. From inside this directory, `mvn test` and `mvn spring-boot:run` also work independently.

This first iteration is a **trusted-local API**, not a multi-tenant authenticated service. Keep the loopback binding; add authentication, authorization, TLS and audited approval identities at a trusted gateway before exposing it. `owner` is descriptive metadata, not authorization.

For isolated local verification/preview, set `RESCUE_METADATA_PATH` to a unique file under your preview data directory, for example:

```powershell
$env:RESCUE_METADATA_PATH = ".\preview-data\metadata.json"
java -jar app\sovereign-rescue-api\target\sovereign-rescue-api-1.0.0.jar
```

Each simultaneously running instance requires a distinct metadata path and port; the metadata file is exclusively locked. The service creates the containing directory. Do not commit preview metadata.

**Kubernetes packaging is not an authentication boundary.** Prefer a ClusterIP-only Service and operator port-forward, never an unauthenticated public Ingress/LoadBalancer. The safe default loopback binding does not accept Service traffic; a packaging override such as `SERVER_ADDRESS=0.0.0.0` exposes the API on the pod network, where it is **still unauthenticated**, even if the Service is ClusterIP-only and the operator uses port-forward. Restrict network access and trusted operators. This is not production multi-tenant isolation; add real authentication/authorization before broader deployment.

## API contract

All responses are JSON; errors have exactly `{ "message": "..." }`. Validation failures are 400, missing workload/run 404, missing approval 403, disabled/unsafe/conflicting operations 409, unavailable configuration/persistence 503, upstream failures 502, timeouts 504. Once a live run is created, operational failures are represented by an explicitly `BLOCKED`, `FAILED` or `ROLLBACK_FAILED` run with events/evidence, **not a successful simulation fallback**.

| Method | Path | Request / response |
|---|---|---|
| GET | `/api/clusters` | Array of `{id,name,namespaces:[...]}`. Configuration, not connectivity. Empty by default; `X-Configuration-Guidance` explains configuration. |
| GET | `/api/workloads` | Workload array; empty until onboarded. |
| POST | `/api/workloads` | Import request → workload, HTTP 201. |
| POST | `/api/discovery` | Same import request → `{dependencies,warnings}` without persisting a workload. |
| GET | `/api/workloads/{id}/runs` | Run array scoped to that workload. |
| POST | `/api/workloads/{id}/runs` | `{mode:"simulation"\|"live",approved:boolean}` → run. |
| GET | `/api/workloads/{id}/runs/{runId}` | Persisted run snapshot, strictly workload-scoped. |
| POST | `/api/workloads/{id}/runs/{runId}/advisor` | No body → run with an evidence-citing Ollama advisor. |
| POST | `/api/workloads/{id}/runs/{runId}/retest` | `{approved:boolean,localImage?:string}` → updated run. |

Import body:

```json
{
  "name": "billing-ledger",
  "namespace": "rescue-lab",
  "clusterId": "static",
  "owner": "payments",
  "environment": "test",
  "criticality": "high",
  "rtoSeconds": 60,
  "rpoSeconds": 0,
  "source": "Deployment YAML",
  "manifest": "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: billing-ledger\nspec:\n  template:\n    spec:\n      containers:\n      - name: worker\n        image: registry.example/billing:v1\n",
  "reference": null
}
```

`name`, `namespace`, `source` are required. `rtoSeconds`/`rpoSeconds` are optional integers 0–604800; absent objectives stay unknown, never silently pass. `clusterId: "static"` (or null/blank) supports offline rendered-manifest imports without a configured cluster; other IDs and their namespaces must be allowlisted. `static` is not a real cluster, is never returned by `/api/clusters`, and cannot be used for cluster-object imports or live execution. Request bodies are limited to 2 MB; manifest strings to 1,000,000 characters and 500 objects.

Sources:

* **`Deployment YAML`**: supplied rendered YAML (JSON Kubernetes objects also work).
* **`Helm Chart`**: render with Helm locally yourself; supply its output as `manifest` and chart/version as `reference`. The service never runs Helm, hooks, plugins, or reads chart paths.
* **`Git Repo`**: supply rendered `manifest` and Git URL/commit/reference metadata in `reference`. No clone, arbitrary URL fetch or server filesystem read. Credential-bearing URLs/query tokens are rejected.
* **`Existing Cluster Objects`**: requires allowlisted `clusterId`, `namespace`, enabled cluster reads, and `reference` equal to an **exact Deployment name**, not a path, selector or command. Reads that Deployment plus Services whose nonempty selectors match its pod-template labels, using kubectl JSON. Discovers declared secret/PVC/etc. references, not their secret values or all transitive dependencies.

These source labels match the dashboard exactly and are preserved in returned workloads. Earlier API aliases `yaml`, `helm`, `git`, `cluster` remain accepted for compatibility. Dependency IDs are 16 hexadecimal hash characters, never ReactFlow group IDs `application` or `boundary`. Discovery uses `/api/discovery`; no fake clusters/workloads or API-error fallback data are generated.

For a namespace containing multiple Deployments, use `source: "Existing Cluster Objects"` and set `reference` to exactly the selected name (for example, `orders-api`, **not** `deployment/orders-api`, a label selector, or a namespace name). `name` remains a friendly workload display name; it is never used to choose a Kubernetes target. Only that Deployment and its selector-matching Services are imported. No `deploymentName` field is required. Offline rendered YAML must contain exactly one Deployment in the selected namespace for live eligibility; multiple Deployments remain importable but live execution is explicitly blocked.

Workload:

```text
{id,name,namespace,clusterId,owner,environment,criticality,rtoSeconds,rpoSeconds,source,
 dependencies:[{id,name,type,boundary:"internal"|"external"|"unknown",critical:boolean,detail}],
 warnings:[],status:"UNVALIDATED",createdAt}
```

Run:

```text
{id,workloadId,mode,status,phase,startedAt,finishedAt,
 events:[{timestamp,severity,message,details}],
 evidence:[{id,requirement,observation,result,source,confidence,timestamp,hash,raw,
            policyReferences,expiresAt,runId}],
 scores:{before:{readiness,confidence},after:{readiness,confidence},
         retest:{readiness,confidence}|null},
 advisor:{source,rootCause,failureChain:[],businessImpact,actions:[],
          evidenceReferences:[],retestPlan:[],riskReduction}|null}
```

Dates are UTC ISO-8601. All percentages are integers 0–100. `raw` is a **sanitized string**, never a complete Kubernetes resource. Evidence result is `PASS`, `FAIL` or `UNKNOWN`; source is `static`, `simulation` or `live`. Dependency types include `service`, `image`, `pvc`, `secret`, `configmap`, `rbac`, `endpoint`, `network-policy`.

Run statuses: `RUNNING`, `SIMULATED`, `FAILURE_OBSERVED`, `RECOVERY_OBSERVED`, `BLOCKED`, `FAILED`, `ROLLBACK_FAILED`, `INTERRUPTED`. There is deliberately **no READY/certification status**. Workload inventory starts `UNVALIDATED`, then atomically reflects the newest run by `startedAt`; active runs display `SIMULATION_RUNNING` or `LIVE_RUNNING`, and completed simulation remains explicitly `SIMULATED`. Updating an older run/advisor does not override a newer run's inventory status.

POST execution is synchronous and bounded. The dashboard can await the POST while displaying busy, and concurrently list/poll runs: run identity, initial baseline, mutation intent, phases and final evidence are persisted. Concurrent operations on the same Deployment/run are refused. Advisor calls never mutate a cluster or scores.

Polling the run list/detail every two seconds during pending POSTs exposes saved phases/evidence; advisor calls persist `ADVISOR_PENDING` plus start/completion/failure events. Retest does **not** require an advisor response: a human may approve a reviewed, configured local-image mapping directly. The UI offers **Download Recovery Observation Certificate** for a fresh, completed live `RECOVERY_OBSERVED` retest with non-null retest scores and fresh supporting evidence. This qualified document certifies only the observed image rollout—not `READY`, full application recovery, registry independence, data integrity, RPO compliance or accreditation. Failed/interrupted retries, rollback failures and stale evidence must not qualify. The UI and reports prominently disclose that the reversible exercise **restores the original image**, including after successful local-image recovery. Full readiness certification remains unavailable: matching image references and cached image IDs cannot establish independence or complete recovery readiness, and this service does not emit `READY`.

## Discovery and information handling

Safe YAML constructor, duplicate-key rejection, alias rejection, depth/object/size limits; multiple documents and nested Kubernetes Lists supported. Discovers arbitrary controller pod specs, container/init-container images, service declarations, PVC references, secret references, service accounts/RBAC declarations, Ingress/endpoint hosts and network-policy declarations. Other-namespace objects are excluded. Exactly one Deployment must remain for live execution; there is no implicit “first deployment” choice. Non-Deployment workloads can still be imported/simulated.

Secret `data`/`stringData`, ConfigMap data, annotations, commands, arguments and literal environment values are never persisted. URI environment variables contribute **only a hostname**, dropping userinfo, paths, query strings and tokens. Complete supplied manifests are discarded after discovery. kubectl output/error text is not returned or persisted. Cluster imports never fetch Secret objects.

* **Internal**: declared in-cluster service/object reference; not proof of geographic or sovereign residency.
* **External**: explicit ExternalName Service target relationship; not automatically an outage or a residency violation.
* **Unknown**: images, PVC storage placement, private/public host routing or unresolved boundary. Dotted DNS names are not automatically classified external; image locality is not inferred from a name.

References are conservative potential critical dependencies, not a reconstructed runtime call graph. Dynamic application connections, CRD-specific semantics, service-mesh behavior, private DNS topology, PV backends and backup integrity may remain unknown. No secret existence/contents or data-plane traffic is inferred.

## Configuration

Use Spring configuration/environment overrides. A **server-owned** configuration example (do not use a production context):

```yaml
rescue:
  metadata-path: ./data/metadata.json
  cluster-read-enabled: false
  live-enabled: false
  kubectl: kubectl
  command-timeout-seconds: 15 # clamped 1..30
  observation-timeout-seconds: 60 # clamped 1..120 per observation window
  poll-millis: 1000 # clamped 10..5000
  clusters:
    - id: isolated-lab
      name: Isolated local lab
      context: operator-approved-lab-context
      namespaces: [rescue-lab]
  targets:
    - cluster-id: isolated-lab
      namespace: rescue-lab
      deployment: billing-ledger
      container: worker
      non-production: true
      local-images:
        "[upstream.example/billing:v1]": registry.lab/billing:v1
  ollama-url: "" # opt-in: http://127.0.0.1:11434
  ollama-model: llama3.2
```

Square-bracket quoting on the local-images map key preserves `/`, `:` and other image-reference characters with Spring configuration binding. Environment example: `RESCUE_METADATA_PATH`, `RESCUE_LIVE_ENABLED`, `RESCUE_CLUSTER_READ_ENABLED`, `RESCUE_OLLAMA_URL`. For lists/maps prefer an operator-controlled YAML configuration or `SPRING_APPLICATION_JSON`.

No context list is obtained from the machine implicitly. Every kubectl invocation includes `--context`, `--namespace`, a request timeout, and fixed resource/verb options; ProcessBuilder executes an argument array, never a shell. Kubeconfig and kubectl executable are operator-trusted configuration. An allowlisted kubeconfig can run its own credential plugin: keep kubeconfigs/plugins under trusted administration.

## Live disruption and recovery safety

Do **not** enable against a real cluster as part of development/testing. Automated tests exclusively use an in-memory kubectl protocol double.

An operator must separately enable live execution and explicitly allowlist a non-production Deployment/container. Every live start and retest requires `approved:true`. Production-named namespaces/environments are rejected. Selected Deployment must additionally have annotation `sovereign-rescue.io/allow-disruption: "true"`, 1–3 replicas, be unpaused, and the selected container must have a readiness probe. Use an isolated lab, namespace-restricted credentials and no concurrent GitOps/controller writer.

1. Preflight effective `get`/`patch` permission on the exact Deployment and `list` permissions for namespace Pods, ReplicaSets and Events. No Secrets permission required.
2. Verify Deployment UID, desired/updated/ready/available replicas, observed generation, controller-owned ReplicaSets/Pods, selected image, actual imageID and readiness before mutation. Healthy baseline pods **do not prove recovery**.
3. Persist mutation intent, original image, container and Deployment UID.
4. Apply a JSON patch affecting **only the selected container image**, with tests of UID, resourceVersion, container name and current image. Inject a unique `sovereign-rescue.invalid/...` image reference. No NetworkPolicy, kubelet/network manipulation or arbitrary kubectl arguments.
5. Observe actual owned pod `ErrImagePull`/`ImagePullBackOff`/`InvalidImageName`/`ErrImageNeverPull` plus a related failure/backoff Event. Timeout is a failure, not fabricated evidence. RollingUpdate may leave old pods serving: this tests **new-image startup failure**, not necessarily total application outage.
6. Initial live run always restores the original image in `finally` and observes rollback health.
7. A live **retest** re-injects and re-observes the failure, then applies the explicitly approved `localImage`, which must exactly match the operator-configured current-image mapping and differ from the original. It times patch-to-healthy rollout, verifies fresh desired/observed generation and controller-owned pod image/readiness, and records actual evidence plus comparison with the supplied RTO.
8. Restore the original image even after successful retest (this is an exercise, not a permanent deployment change). Failure/timeout also triggers rollback. Rollback refuses to overwrite an unrelated concurrent image or replaced Deployment.

Observation windows are bounded; each read command also has an independent timeout. Worst-case end-to-end time includes preflight, three/four reads per poll, mutation, recovery and rollback windows (with defaults, allow several minutes; conservative upper bound approximately 12 minutes for a recovery retest). A stuck command cannot run indefinitely.

Failure to verify rollback yields `ROLLBACK_FAILED`, explicit intervention events and target quarantine. Abrupt termination cannot guarantee `finally`: unfinished runs become `INTERRUPTED` on restart and quarantine matching targets. **Manual operator reconciliation is required**: stop the service, use persisted original-image/UID intent to inspect and safely restore the lab Deployment, archive the metadata, and only then move to a new metadata file/re-onboard if resuming tests. There is intentionally no API “clear safety failure” bypass.

Metadata write failure cannot suppress the compensating rollback attempt. Process death, permanent API outage, admission rejection, concurrent controllers and storage failure can still prevent rollback; this is not a crash-proof cluster transaction. Supply emergency lab operator access.

## Scores, evidence and advisor

Scores are computed, never canned improvements: latest evidence per requirement; readiness = `100 * PASS count / all requirement count`. `UNKNOWN` and expired evidence do not pass. Confidence = average latest current evidence confidence, with expired evidence contributing zero. Static evidence is capped at 50, simulation at 70; live observations use explicit measurement confidence (90/95) while unmeasured application/data requirements contribute zero. These are explainable implementation heuristics, **not statistically calibrated probabilities**.

Baseline records declaration/boundary coverage and unknown recovery/data checks. Simulation explicitly hypothesizes unavailable upstream images/external dependencies, never calls kubectl, and never invents recovery. Simulation retest applies no image and provides no automatic uplift. Live scores require observed failure/rollout/rollback; data integrity remains unknown even if all Pods are Ready. RPO is stored as an objective but **not measured** by this image exercise.

`before` is the original run baseline, `after` is its completed exercise score, `retest` is the latest approved retest score. Retests preserve earlier evidence and the original scores. Evidence IDs/run IDs, UTC timestamps, one-hour expiry, SHA-256 hashes and `evidence-provenance-v1` policy references are included. Hash input is newline-joined `id,runId,requirement,observation,result,source,confidence,timestamp,expiresAt,raw`; policyReferences are a static version label. Hashes support content comparison, not signatures or proof against a metadata-file administrator. Stored scores are observation-time snapshots; they are not recomputed merely by polling later.

Advisor uses only a configured **loopback Ollama** server, 2s connect/30s read timeout, bounded prediction count, sanitized evidence summaries with actual IDs/source/expiry, strict JSON shape and nonempty valid evidence citations. No third-party upload. The response source is always `ollama`; unavailable/uncited responses yield JSON errors, not deterministic text mislabeled AI. IDs are checked, not semantic truth: advice remains untrusted hypotheses and is never automatically executed. Only the separately configured/approved local-image recovery action is executable.

## Persistence and verification

Single-process file store with exclusive metadata lock, full snapshot copy-on-save, fsynced staging file and atomic replacement. Non-atomic filesystems are rejected, never silently used; keep metadata on a local volume with restricted OS permissions. Atomic replacement protects against torn files, not full host/disk loss. Back up metadata separately. Manifests and Kubernetes secret values are not stored. Interrupted runs retain evidence and operator rollback intent.

Tests cover arbitrary names, YAML/List/multi-document behavior, secret/URL credential redaction, unsafe YAML, workload/run isolation, reloading metadata, interrupted state, score provenance/caps, API errors, no-default-live guards, permission preflight, exact-target ownership, image failure/event observation, approved local recovery, rollback/timeouts/concurrent changes/quarantine, and cited local Ollama protocol responses. No tests contact Kubernetes or a real model.

Prior art: follows existing `clone-recovery-service`'s independent Maven/Spring parent, explicit approval gate, bounded Ollama JSON client and evidence hashing patterns. Its in-memory repository was deliberately **not reused** because this service requires atomic persistent state; no sibling-module build/install prerequisite is introduced.
