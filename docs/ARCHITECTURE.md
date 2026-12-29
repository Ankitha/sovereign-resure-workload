# Sovereign Rescue — Architecture and End-to-End Walkthrough

> **RESCUE** — **R**ecovery **E**vidence for **S**overeign **C**ontinuity **U**nder **E**xclusion.

> 💡 **New to this project, or explaining it to someone who is?**
> Read [**HOW-IT-WORKS.md**](HOW-IT-WORKS.md) first — the same system told as a story, in
> plain language, with no Kubernetes knowledge assumed. This document is the reference
> manual you come back to for exact names, routes, and guard clauses.

This document is the pin-to-pin explanation of what this repository builds, how the
pieces fit together, and what happens — call by call — from the moment an operator
onboards an application to the moment a signed recovery report is produced.

Every claim below was verified against source in this repository. Where something is
*not* proven, this document says so explicitly rather than rounding up. That is not
modesty; it is the product thesis applied to its own documentation.

---

## 1. The problem, in one paragraph

For years, sovereignty was measured by **where data lived**. A workload was declared
sovereign because its data sat inside a national boundary, its dashboard was green, and
its residency attestation passed. But a green dashboard describes a system that is
*already running*. The moment that system has to **recover** — pull an image, obtain an
identity token, admit a remote operator — it reaches for dependencies that live outside
the boundary. Under exclusion, those reaches fail. The application was sovereign while
it was running; it could not recover sovereignly.

**Sovereign Rescue measures the second property.** It is not a monitoring tool and not a
compliance checklist. It takes a real Kubernetes application, deliberately breaks the
thing that recovery depends on, watches whether the application actually comes back
inside the boundary, and emits **evidence** — hash-sealed, time-bounded, confidence-capped
observations — rather than an opinion.

The single invariant the entire codebase is built around:

> **Never state more confidence than the evidence supports.**

You will see this enforced mechanically in §8 (confidence caps and TTL), §10 (AI output
must cite real evidence IDs or be rejected), and §12 (a silently dropped dependency is
treated as the worst possible failure).

---

## 2. Critical framing: this repository contains three independent tracks

This is the single most important thing to understand before explaining the project to
anyone, and the easiest thing to get wrong. The repo has four Maven modules and a React
app, but **they are not one pipeline**. They are three separate tracks with almost no
runtime coupling.

```mermaid
flowchart TB
  subgraph A["TRACK A - The live product, what the dashboard drives"]
    direction LR
    UI["sovereign-rescue-dashboard<br/>React + Vite, port 5173"]
    API["sovereign-rescue-api<br/>Spring Boot, Java 21, port 8090"]
    KC["kubectl subprocess"]
    K8S["Kubernetes cluster"]
    UI -->|"/api proxy"| API --> KC --> K8S
  end

  subgraph B["TRACK B - Operator CLI for the two-cluster AKS demo"]
    direction LR
    PS["scripts/Invoke-AksE2E.ps1"]
    SE["scenario-engine<br/>executable jar, CLI"]
    AKS["AKS recovery cluster"]
    PS -->|"java -jar ... run"| SE --> AKS
  end

  subgraph C["TRACK C - Parallel implementation, NOT deployed"]
    direction LR
    CRS["clone-recovery-service<br/>Spring Boot, port 8081"]
    LIB["scenario-engine<br/>consumed as a library"]
    CRS --> LIB
  end

  ORD["orders-api - the deliberately-flawed demo workload<br/>Java 17, runs in-cluster as the thing being tested"]
  K8S -.->|"target of a live run"| ORD
  AKS -.-> ORD
```

**How this was verified, so you can defend the claim:**

| Claim | Evidence |
| --- | --- |
| `sovereign-rescue-api` has **no** internal module dependencies | Its `pom.xml` declares only `spring-boot-starter-web`, `spring-boot-starter-validation`, `snakeyaml`, and test scope. Nothing from `com.sovereignrescue` siblings. |
| The dashboard never talks to Track B or C | Grep across `app/sovereign-rescue-dashboard/src`, `k8s/`, and `scripts/` for `8081`, `clone-recovery`, `scenario-engine` returns **zero** dashboard matches. |
| `clone-recovery-service` is never deployed | No Kubernetes manifest and no script references it. |
| `scenario-engine` reaches production only as a CLI | Referenced only by `scripts/Invoke-AksE2E.ps1` (lines 286, 335–345) and as a `<dependency>` in `clone-recovery-service/pom.xml`. |

When you present this project, **lead with Track A**. Track B is the credibility demo on
real Azure. Track C is a parallel, more ambitious design that is not wired in — presenting
it as the shipped path would itself violate the honesty invariant.

### Two disruption engines, two different models

The most common question this repo provokes is *"why are there two things that break
Kubernetes?"* They answer different questions:

| | **Track A — `LiveRunner`** | **Track B — `scenario-engine`** |
| --- | --- | --- |
| Unit of reasoning | One Deployment and its container image | A whole dependency **graph** |
| Question answered | "Can this workload recover when its image is unreachable?" | "If these nodes and edges fail, what is the blast radius per recovery phase?" |
| Disruption | Patch the image to an unpullable one | Pod delete, scale-to-zero, NetworkPolicy isolate / DNS egress removal |
| Driven by | The dashboard, over HTTP | A CLI, from a PowerShell E2E script |
| Output | Hash-sealed evidence ledger, confidence-capped | `DisruptionResult` report JSON + audit events |
| Safety model | 8-clause `guard()` + 5 runtime gates | `LIVE_GUARDED` + approval token + compile-time cluster constants |
| Persistence | File-backed, crash-reconciled | Report file only |

They share a philosophy — preflight, cache state, mutate minimally, always roll back,
refuse to overwrite concurrent changes — but **no code**.

The rest of this document covers Track A in depth (§3–§13), then Tracks B and C (§14–§15).

---

## 3. Track A — component architecture

```mermaid
flowchart TB
  subgraph Browser
    RC["React 18 + MUI + React Flow<br/>6 tabs"]
    CTX["PlatformContext<br/>polling 2000 ms while busy"]
    MDL["model.js<br/>derived state, no server logic"]
    RC --- CTX --- MDL
  end

  subgraph SpringBoot["sovereign-rescue-api - bound to 127.0.0.1:8090"]
    FLT["RequestSafetyFilter<br/>2 MB POST cap, HIGHEST_PRECEDENCE"]
    CTRL["ApiController<br/>9 endpoints under /api"]
    SVC["WorkloadService<br/>orchestrator, per-run ReentrantLock"]
    INS["ManifestInspector<br/>hardened SnakeYAML"]
    EVD["EvidenceSupport<br/>hashing, capping, scoring"]
    LIVE["LiveRunner<br/>8-clause guard, JSON Patch, observe, rollback"]
    ADV["AdvisorService<br/>loopback-only LLM"]
    DET["DeterministicAnalyzer<br/>rule-based fallback"]
    STORE["MetadataStore<br/>JSON + exclusive FileLock"]
    FLT --> CTRL --> SVC
    SVC --> INS
    SVC --> EVD
    SVC --> LIVE
    SVC --> ADV
    SVC --> DET
    SVC --> STORE
  end

  KUBE["KubectlClient<br/>subprocess, 2 MB cap, virtual threads"]
  CLUSTER[("Kubernetes API")]
  DISK[("./data/metadata.json<br/>atomic move + .lock")]
  OLLAMA["Ollama on localhost<br/>optional, off by default"]

  MDL -->|"fetch /api"| FLT
  LIVE --> KUBE
  KUBE --> CLUSTER
  STORE --> DISK
  ADV -->|"loopback only"| OLLAMA
```

### Module inventory

| Module | Language / runtime | Port | Role | Status |
| --- | --- | --- | --- | --- |
| `app/sovereign-rescue-api` | Java **21**, Spring Boot | 8090, bound `127.0.0.1` | The platform. Orchestration, evidence, live safety, persistence. | **Live product** |
| `app/sovereign-rescue-dashboard` | Node 22, React 18, Vite, MUI | 5173 dev | Operator console. Six tabs. Proxies `/api` → 8090. | **Live product** |
| `app/orders-api` | Java **17**, Spring Boot | 8080 | The demo workload under test. Deliberately non-sovereign. | Target, not platform |
| `scenario-engine` | Java **21**, shaded `-all.jar` CLI | n/a — CLI | Graph + policy + scenario disruption engine. Main class `io.github.sovereignrescue.cli.SovereignRescueCli`. | Track B |
| `app/clone-recovery-service` | Java 21, Spring Boot | 8081 | Clone-and-verify recovery design. 16 endpoints. | Track C — not deployed |

Note the JDK split: `orders-api` targets **Java 17** while the platform modules target
**Java 21**. CI reflects this with separate jobs and different JDK setups.

---

## 4. The API contract — exactly nine endpoints

`ApiController` exposes nine routes under `/api`. There are no others.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/clusters` | List connected kube contexts plus the reserved `static` offline workspace. |
| `GET` | `/workloads` | Inventory with a derived status pill per workload. |
| `POST` | `/workloads` | Onboard an application. Triggers manifest inspection. |
| `POST` | `/discovery` | Dry-run dependency discovery before committing to onboarding. |
| `GET` | `/workloads/{id}/runs` | Run history for a workload. |
| `POST` | `/workloads/{id}/runs` | **Start a run** — simulated or live. |
| `GET` | `/workloads/{id}/runs/{runId}` | Poll a single run. This is what the 2 s dashboard loop hits. |
| `POST` | `/workloads/{id}/runs/{runId}/advisor` | Ask the local LLM for a recovery recommendation. |
| `POST` | `/workloads/{id}/runs/{runId}/analysis` | Deterministic, rule-based analysis of the ledger. |
| `POST` | `/workloads/{id}/runs/{runId}/retest` | Re-run the disruption with a local-image remediation applied. |

Two cross-cutting protections sit in front of every one of these:

- **`RequestSafetyFilter`** (`@Order(HIGHEST_PRECEDENCE)`) rejects any POST whose body
  exceeds **2,000,000 bytes** with HTTP 413, checking both `Content-Length` *and* the
  actual stream via `readNBytes(MAX_BYTES + 1)` — so a lying header does not get through.
  It then re-wraps the consumed body so downstream binding still works.
- **Per-run locking.** `WorkloadService.lock(runId)` takes a `ReentrantLock` with
  `tryLock`; a second concurrent operation on the same run is refused with
  *"Run operation already in progress"* rather than interleaved.

---

## 5. The domain model and run lifecycle

### The real vocabulary

Two enumerations drive the entire UI. Getting them wrong is the most common source of
bugs in this codebase, so they are written out here exhaustively.

**Run `status`** — the coarse outcome:

| Status | Meaning |
| --- | --- |
| `RUNNING` | In flight. |
| `SIMULATED` | Completed as a simulation — no cluster was touched. |
| `BLOCKED` | A guard refused the operation. This is a *success* of the safety system. |
| `ROLLBACK_FAILED` | The workload could not be restored. Quarantines the target. |
| `INTERRUPTED` | The process died mid-run; reconciled at next startup. |
| `RECOVERY_OBSERVED` / `FAILURE_OBSERVED` | Live outcomes set by `LiveRunner`. |

**Run `phase`** — the fine-grained step: `BASELINE`, `SIMULATION`, `SIMULATED_RETEST`,
`COMPLETE`, `ADVISOR_PENDING`, `ROLLBACK`, `MANUAL_RECONCILIATION_REQUIRED`, `PREFLIGHT`,
`DISRUPTION`, `RETEST_DISRUPTION`, `FAILURE_OBSERVED`, `LOCAL_IMAGE_RECOVERY`.

> There is no `TESTING`, no `RECOVERING`, and no `PENDING` status anywhere in the API.
> An earlier version of the dashboard's `isRunActive()` tested for `TESTING` — a status
> the server never emits — so the polling loop's re-entrancy guard silently never fired.
> That defect was proven by stashing the fix and watching the new test fail `false !== true`,
> then fixed. The only legitimate use of the string `TESTING` is a **UI-local synthetic
> label** in `Validation.jsx`, which is display-only and never compared against server state.

### State machine

```mermaid
stateDiagram-v2
  [*] --> BASELINE: POST /runs
  BASELINE --> SIMULATION: live disabled or not approved
  BASELINE --> PREFLIGHT: live path, guard passed
  BASELINE --> BLOCKED: guard refused

  SIMULATION --> COMPLETE
  PREFLIGHT --> DISRUPTION
  DISRUPTION --> FAILURE_OBSERVED: waiting reason AND matching Event
  DISRUPTION --> RECOVERY_OBSERVED: full rollout equality
  FAILURE_OBSERVED --> ROLLBACK
  RECOVERY_OBSERVED --> ROLLBACK
  ROLLBACK --> COMPLETE: image restored and rollout awaited
  ROLLBACK --> MANUAL_RECONCILIATION_REQUIRED: UID changed or concurrent image change
  MANUAL_RECONCILIATION_REQUIRED --> [*]: status ROLLBACK_FAILED, target quarantined

  COMPLETE --> ADVISOR_PENDING: POST /advisor
  ADVISOR_PENDING --> COMPLETE: advice returned or rejected
  COMPLETE --> RETEST_DISRUPTION: POST /retest with localImage
  RETEST_DISRUPTION --> LOCAL_IMAGE_RECOVERY: local image pulled inside boundary
  LOCAL_IMAGE_RECOVERY --> COMPLETE

  BLOCKED --> [*]
  COMPLETE --> [*]
  [*] --> INTERRUPTED: process died mid-run
  INTERRUPTED --> [*]: reconciled at startup
```

---

## 6. End-to-end sequence — the complete story

This is the full path from an empty dashboard to a signed report. Track A only.

### 6.1 Onboarding and discovery

`Workloads.jsx` drives a five-step wizard:
`Select Cluster → Choose Namespace → Import Workload → Discover Dependencies → Generate Scorecard`,
with four import sources: *Deployment YAML*, *Helm Chart*, *Git Repo*, *Existing Cluster Objects*.

```mermaid
sequenceDiagram
  autonumber
  actor Op as Operator
  participant UI as Dashboard
  participant API as ApiController
  participant SVC as WorkloadService
  participant INS as ManifestInspector
  participant KC as KubectlClient
  participant ST as MetadataStore

  Op->>UI: Open Workloads, start wizard
  UI->>API: GET /clusters
  API-->>UI: kube contexts plus reserved "static" workspace

  Note over Op,UI: Namespace validated client-side, max 63 chars

  Op->>UI: Name, owner, criticality, RTO, RPO,<br/>exact Deployment name OR pasted manifests
  UI->>API: POST /discovery
  alt Import source is Existing Cluster Objects
    API->>SVC: discover
    SVC->>KC: kubectl get deployment plus selector-matched Services
    KC-->>SVC: JSON, capped at 2 MB
  else Pasted YAML, Helm or Git
    API->>SVC: inspect manifests
    SVC->>INS: parse with hardened SnakeYAML
  end
  INS-->>SVC: dependencies and warnings
  SVC-->>UI: declared dependencies, boundary classification

  Note over UI: Discovery identifies declared dependencies,<br/>not hidden runtime traffic

  Op->>UI: Confirm scorecard
  UI->>API: POST /workloads
  API->>SVC: create then inspect
  SVC->>ST: persist, atomic move
  ST-->>UI: workload id
```

The wizard deliberately forces an **exact Deployment name**, with helper text stating
*"Resource name only, not deployment/name or a label selector. Friendly application names
never select cluster resources."* This exists because a fuzzy selector is how a test tool
accidentally disrupts the wrong workload.

### 6.2 The run — baseline, disruption, observation, rollback

```mermaid
sequenceDiagram
  autonumber
  actor Op as Operator
  participant UI as Dashboard
  participant SVC as WorkloadService
  participant LR as LiveRunner
  participant KC as KubectlClient
  participant K8S as Kubernetes
  participant EV as EvidenceSupport
  participant ST as MetadataStore

  Op->>UI: Start run
  UI->>SVC: POST /workloads/{id}/runs
  SVC->>SVC: lock runId via tryLock
  SVC->>EV: baseline evidence, static, confidence capped at 50
  SVC->>ST: persist run, status RUNNING, phase BASELINE

  alt live-enabled is false, the default
    SVC->>EV: simulate, confidence capped at 70
    SVC-->>UI: status SIMULATED, phase COMPLETE
  else live path
    SVC->>LR: execute
    LR->>LR: guard, 8 clauses, see section 9
    alt any clause fails
      LR-->>UI: status BLOCKED plus the exact reason
    else guard passes
      LR->>LR: tryLock on cluster/ns/deployment
      LR->>ST: quarantine scan for INTERRUPTED or ROLLBACK_FAILED runs
      LR->>KC: kubectl auth can-i get/patch deployment, list pods, replicasets, events
      KC-->>LR: preflight verdict
      Note over LR: also asserts annotation allow-disruption=true,<br/>not paused, replicas 1 to 3, readinessProbe present

      LR->>KC: JSON Patch, four test ops then one replace of the image
      Note over KC,K8S: test metadata uid, resourceVersion,<br/>container name and image, so a concurrent<br/>change fails the patch instead of clobbering
      KC->>K8S: apply patch
      LR->>KC: poll deployment, owned pods and events
      K8S-->>KC: rollout status

      alt waiting reason AND matching Event on the same pod UID
        LR->>EV: FAILURE_OBSERVED, live, confidence 100
      else full rollout equality reached
        LR->>EV: RECOVERY_OBSERVED, live, confidence 100
      end

      LR->>LR: finally, rollback
      alt UID changed
        LR-->>ST: Deployment was replaced, ROLLBACK_FAILED, quarantine
      else current image is neither failureImage nor changedImage
        LR-->>ST: Concurrent image change, manual reconciliation required
      else
        LR->>KC: patch image back, await rollout
        LR->>EV: append application-data-integrity = UNKNOWN
      end
    end
  end
  SVC->>ST: persist via pending file plus ATOMIC_MOVE
  loop every 2000 ms while busy or activeRun
    UI->>SVC: GET /workloads/{id}/runs/{runId}
  end
```

Two details worth calling out when presenting:

1. **Failure detection requires two independent signals.** A container waiting reason in
   `{ImagePullBackOff, ErrImagePull, InvalidImageName, ErrImageNeverPull}` alone is not
   enough; there must also be a Kubernetes Event with a reason in
   `{Failed, BackOff, ErrImageNeverPull, InspectFailed}` on *that exact pod UID*. Pods are
   first filtered to those owned — via `ownerReferences` with `controller=true` — by
   ReplicaSets owned by the target Deployment's UID. This is how the tool avoids
   attributing an unrelated pod's failure to the workload under test.

   Recovery is equally strict: `templateMatches && ready == desired &&
   observedGeneration >= generation && updatedReplicas == readyReplicas ==
   availableReplicas == replicas == desired`. Partial rollout is not recovery.

2. **`application-data-integrity` is always recorded as `UNKNOWN`.** The platform can
   observe that a pod came back. It cannot observe that the data inside it is correct, so
   it refuses to claim that it did. This single line is the clearest expression of the
   honesty invariant in the whole codebase.

### 6.3 Analysis, advice, retest, report

```mermaid
sequenceDiagram
  autonumber
  actor Op as Operator
  participant UI as Dashboard
  participant SVC as WorkloadService
  participant ADV as AdvisorService
  participant OL as Ollama on localhost
  participant DET as DeterministicAnalyzer
  participant LR as LiveRunner

  Op->>UI: Request analysis
  UI->>SVC: POST /runs/{runId}/analysis
  SVC->>DET: analyze ledger
  DET-->>UI: findings with source deterministic,<br/>every claim restates ledger evidence and cites IDs

  Op->>UI: Ask the advisor
  UI->>SVC: POST /runs/{runId}/advisor
  SVC->>SVC: phase = ADVISOR_PENDING
  SVC->>ADV: advise
  ADV->>ADV: validate URL, scheme http or https,<br/>host must be localhost, 127.0.0.1 or ::1,<br/>no userinfo, query or fragment
  alt URL is not loopback
    ADV-->>UI: 503 evidence is not uploaded externally
  else
    ADV->>OL: prompt, evidence framed as untrusted DATA not instructions,<br/>commands forbidden, JSON only, 2s connect, 30s read, 100 KB cap
    OL-->>ADV: JSON
    ADV->>ADV: must cite actual evidence IDs, no null fields
    alt validation fails
      ADV-->>UI: 502 no deterministic output is labeled AI
    else
      ADV-->>UI: recommendation with cited evidence IDs
    end
  end

  Op->>UI: Retest with a local image
  UI->>SVC: POST /runs/{runId}/retest
  SVC->>LR: localImage must equal the mapped local image<br/>and must differ from the original
  LR-->>UI: phase RETEST_DISRUPTION then LOCAL_IMAGE_RECOVERY

  Op->>UI: Executive report
  UI->>UI: reportText renders the sealed ledger
```

---

## 7. Where the state lives — `MetadataStore`

Everything durable is a single JSON document at `rescue.metadata-path`, default
`./data/metadata.json`.

- **Single-instance enforcement.** An exclusive `FileLock` is taken on a sibling `.lock`
  file. A second instance **fails to start** rather than racing the first one's writes.
- **Copy-on-write.** `State` is replaced wholesale, never mutated in place.
- **Atomic persist.** Writes go to `.pending` and then `Files.move(..., ATOMIC_MOVE)`,
  with **5 retries** specifically for Windows anti-virus `AccessDeniedException` — a real
  operational defect that was hit and handled, not a theoretical one.
- **Crash reconciliation in the constructor.** On startup, any run still unfinished is
  rewritten to `INTERRUPTED` / `MANUAL_RECONCILIATION_REQUIRED`, and any stranded
  `ADVISOR_PENDING` is resolved. The system never lies about a run it cannot account for.
- **`updateInventory()`** picks the latest run **chronologically** via `Instant.parse`
  — not by list order — and maps `RUNNING` to `SIMULATION_RUNNING` or `LIVE_RUNNING` for
  the inventory pill.

> The same chronological-ordering bug existed on the client: `model.js#currentRun` used
> list order rather than timestamp. Proven with a regression test distinguishing
> `...03Z` from `...03.001Z` — the old code failed `'a' !== 'b'` — then fixed to a
> `Date.parse` sort with an `-Infinity` fallback and an `id` tiebreak.

---

## 8. The evidence model — `EvidenceSupport`

This is the scoring core and the mechanical enforcement of the honesty invariant.

**Confidence is capped by source. It is not a free-form number.**

| Source | Max confidence | Rationale |
| --- | --- | --- |
| `static` | **50** | Read a manifest. Never observed anything run. |
| `simulation` | **70** | Modelled a failure. Did not touch a cluster. |
| `live` | **100** | Actually broke it and watched what happened. |

**Time-bounding.** Every observation carries a **3600 s TTL**. Expired evidence
contributes **0 confidence and cannot pass** — a recovery proven last quarter is not a
recovery proven today.

**Sealing.** Each record's hash is `sha256:` over a newline-joined canonical form:
`id`, `runId`, `requirement`, `observation`, `result`, `source`, *clamped* confidence,
`timestamp`, `expiresAt`, `sanitizedRaw`. Note that the **clamped** value is hashed, so
the cap cannot be bypassed after the fact.

**Scoring.** `score()` keeps exactly **one latest observation per requirement** via
`LinkedHashMap` overwrite — you cannot inflate a score by repeating the same passing
check. Readiness is `100 * pass / latest.size()`; confidence is the mean.

---

## 9. The live-safety guard chain — `LiveRunner.guard()`

Before any live run touches a cluster, **all eight** clauses must pass:

1. Explicit operator **approval** present.
2. `rescue.live-enabled` is true. **Default is `false`.**
3. Cluster **and** namespace are both allowlisted.
4. Exactly **one** Deployment is selected — never a set.
5. Production rejected by regex `.*(^|[-_\s])(prod|production)([-_\s]|$).*`, applied to
   **both** the namespace and the declared environment.
6. `default`, `kube-system`, `kube-public`, `kube-node-lease` are rejected outright.
7. An explicit `rescue.targets` entry must match cluster + namespace + deployment **and**
   be marked `nonProduction`.
8. The allowlisted container must actually exist in that Deployment.

Then, inside `execute()`, five more runtime gates: the per-Deployment lock, the quarantine
scan, the `kubectl auth can-i` preflight, the required
`sovereign-rescue.io/allow-disruption=true` annotation, and the shape checks — not paused,
**replicas between 1 and 3**, a `readinessProbe` declared, and the image matching
`[A-Za-z0-9._:/@-]{1,500}`.

A refusal produces status `BLOCKED` with the specific reason. **`BLOCKED` is a good
outcome** — it means the safety system worked. It is not an error to be suppressed.

---

## 10. The AI layer — and why it is constrained

Two components, deliberately separated.

**`AdvisorService`** is the LLM path, and it is **loopback-only by construction**: the
configured URL must use scheme `http`/`https`, have a host in
`{localhost, 127.0.0.1, [::1]}`, and carry no userinfo, query, or fragment. Anything else
returns **503 — "evidence is not uploaded externally."** A tool that asks workloads to
prove they can operate under exclusion cannot itself phone home.

Its prompt frames the evidence ledger as **untrusted data, not instructions**, forbids
command output, and demands JSON only — prompt-injection defence, since the evidence
contains strings harvested from customer manifests. The response is then **validated**:
it must cite **actual evidence IDs** (`ids.containsAll(...)`) and have no null fields, or
it is rejected with **502 — "no deterministic output is labeled AI."** Transport limits
are 2 s connect, 30 s read, a 100 KB cap, and `num_predict 1000`.

**`DeterministicAnalyzer`** is the rule-based path. It emits `source="deterministic"` and
*never* `"ollama"`, so rule-based output can never be mistaken for model output. Every
finding restates ledger evidence and carries IDs. It exists so the platform still works
with no model inside the boundary — the same independence it asks of the workloads it
assesses.

Ollama is **off by default**: the baseline config ships `ollamaUrl=""` alongside
`liveEnabled=false` and `clusterReadEnabled=false`.

---

## 11. Talking to Kubernetes — `KubectlClient`

There is no Java Kubernetes client. The platform shells out:
`kubectl --context <ctx> --namespace <ns> --request-timeout=Ns`.

- Output is read on a **virtual thread** and **capped at 2 MB**.
- `waitFor(timeout + 2s)`, then **forcible termination of the whole process tree** via
  `descendants()`.
- On failure, stdout is **suppressed** — cluster payloads are not leaked into error text.
- `discover()` returns one exact Deployment plus its label-selector-matching Services.
- `"static"` is a **reserved sentinel** for the offline workspace; using it as a real
  cluster always throws.

---

## 12. Dependency discovery — `ManifestInspector`

YAML parsing is the most dangerous input path in the product, so it is hardened:
SnakeYAML `SafeConstructor`, `allowDuplicateKeys=false`,
**`maxAliasesForCollections=0`** (billion-laughs defence), depth 40, a 1 MB codepoint
limit, ≤500 objects, ≤20 nesting levels.

It classifies Service, PVC, PV, Secret, ConfigMap, RBAC, NetworkPolicy, Ingress,
Endpoints, and EndpointSlice, then walks pod specs for `image`, `secretKeyRef`,
`configMapRef`, `secretName`, `imagePullSecrets`, `persistentVolumeClaim`,
`serviceAccountName`, `env.value`, and `host`.

**It never reads `data`, `stringData`, `annotations`, `command`, or `args`** — secret
values simply never enter the process.

`normaliseHost()` extracts hostnames from bare hosts, `host:port`, and comma-separated
broker lists, rejecting anything containing `@`, `/`, or `?`, and dropping single-label
and all-numeric non-IPv4 tokens. The source carries an explicit note that a **silently
dropped dependency is the worst failure this tool can have**, because a missed dependency
*inflates* the sovereignty posture — the exact lie the product exists to prevent.

Dependency IDs are stable: `hash(type + ":" + name).substring(7, 23)`.

---

## 13. The dashboard

React 18 + MUI + React Flow on Vite, Node 22. Six tabs, with `api.js` calling `/api`
through the Vite dev proxy to 8090.

| Surface | What it does |
| --- | --- |
| **Workloads** | The five-step onboarding wizard (§6.1). Hidden in `mission` mode. |
| **Dependency Map** | React Flow graph with blast-radius prediction and search dimming. |
| **Validation** | Drives runs. Computes `activeStep` from `run.phase` substrings. |
| **Evidence Center** | The sealed ledger — hashes, sources, confidence, expiry. |
| **AI Rescue** | Advisor and deterministic analysis side by side. |
| **Executive Report** | `reportText()` renders the narrative from the ledger. |

Behavioural details that matter:

- **`mission` mode** hides `/workloads` and redirects it to `/dependencies`.
- Legacy routes are preserved: `/boundary` and `/graph` → `/dependencies`;
  `/scenarios`, `/timeline`, `/scores`, `/compare` → `/validation`.
- `PlatformContext` polls every **2000 ms** while `busy || activeRun`.
- `runAction` re-entrancy guard:
  `!workload || operation.current || activeRun || historyLoadedFor !== selectedId`.
- `model.js` holds **derived state only**. It contains no server logic — which is
  precisely why the two defects it did contain (`isRunActive`, `currentRun`) were
  invisible until tested directly.

---

## 14. Track B — `scenario-engine`, the graph-based disruption engine

This is the largest and most sophisticated module in the repository, and it is *not* a
script wrapper. It is a **standalone Java 21 CLI** shaded into
`scenario-engine-0.1.0-all.jar`, main class
`io.github.sovereignrescue.cli.SovereignRescueCli`. Where the platform API (Track A)
reasons about *one Deployment and its image*, the scenario engine reasons about a
**whole dependency graph, a sovereignty policy, and a scenario** — and can execute
against a real cluster.

### 14.1 Pipeline

```mermaid
flowchart LR
  IN["--graph<br/>--policy<br/>--scenario"] --> LOAD["load"]
  LOAD --> VAL["InputValidator<br/>validateAll"]
  VAL --> PROJ["GraphProjectionEngine<br/>project"]
  PROJ --> POL["PolicySafetyEvaluator<br/>evaluate"]
  POL -->|"applicable AND eligible"| EXEC["SafeScenarioExecutor<br/>run"]
  POL -->|"rejected"| REJ["REJECTED audit event"]
  EXEC --> AD["ScenarioActionAdapter<br/>logical / noop / kubernetes"]
  AD --> OUT["DisruptionResult<br/>report JSON"]
  REJ --> OUT
```

### 14.2 CLI surface

| Subcommand | Behaviour |
| --- | --- |
| `validate` | Loads graph/policy/scenario, runs `InputValidator.validateAll`, prints conformance to schema `1.0`. |
| `simulate` | Logical projection only. **`--live` is explicitly rejected** — *"No live-capable adapter is included."* Returns `SAFETY_ERROR` if any audit event is `REJECTED`. |
| `plan` | Kubernetes **dry run** — `kubernetes(..., true)`. |
| `run` | **Guarded live** Kubernetes execution. Requires `--approval LIVE_GUARDED`. |
| `catalog` | Lists built-in scenarios, or exports them with `--output`. |

Options: `--graph`, `--policy`, `--scenario` / `--scenario-id`, `--output`,
`--adapter logical|noop`, `--environment`, `--timeout-seconds`, and for the Kubernetes
paths the mandatory `--subscription-id`, `--tenant-id`, `--cluster-resource-id`,
`--namespace`. Exit codes are `0`, `2`, `3`, `4`.

### 14.3 Domain model

`io.github.sovereignrescue.model.Domain` defines the whole vocabulary as Java records and
enums — including `NodeType` (14 values: `SERVICE`, `IDENTITY`, `OPERATOR`,
`ARTIFACT_REGISTRY`, `PACKAGE_FEED`, `SECRET_KEY`, `BACKUP`, `MONITORING`, `DNS_NETWORK`,
`CERTIFICATE`, `EXTERNAL_API`, …), `BoundaryLocation` (`INTERNAL`/`EXTERNAL`),
`RecoveryPhase` (`RUN`, `OBSERVE`, `REBUILD`, `RECOVER`, `PATCH`), 13 `RelationshipType`
values, and `SafetyClassification` (`LOGICAL_ONLY`, `DRY_RUN_SAFE`, `LIVE_GUARDED`).

The sample graph `graph/orders-api.graph.json` is **deliberately adversarial**. The
`orders-api` node is internal and approved; but the edge `orders-api → public-registry`
is `pulls-image-from`, `critical: true`, `crossesBoundary: true`,
`requiredFor: ["recover","rebuild"]`, `fallback: null` — and is flagged **`hidden`**. The
file carries explicit `plantedFindings` (`PF-1`…`PF-3`) with a `requirementId`, a
`provenBy`, and an `expectedFailureChain`. In other words, the fixture encodes exactly the
class of failure the product exists to surface: a dependency that is invisible while the
system is running and fatal when it tries to recover.

### 14.4 Graph projection — the blast-radius model

`GraphProjectionEngine.project()` applies each scenario action to mutable
`unavailableNodes` / `degradedNodes` / `unavailableEdges` sets, recording the delta per
action. Action semantics include `EXTERNAL_NETWORK_LOSS` (marks every boundary-crossing
edge *and* every edge targeting an external node unavailable), `REGISTRY_UNAVAILABLE`,
`OPERATOR_UNAVAILABLE`, `IDENTITY_UNAVAILABLE`, `PACKAGE_FEED_UNAVAILABLE`,
`MONITORING_UNAVAILABLE`, `LATENCY_DEGRADATION`, and region/zone outages.

Then, **per recovery phase**, `analyzePhase()` propagates failure iteratively:

- only edges whose `criticalPhases` include that phase are considered;
- only `required` edges propagate;
- **an available fallback suppresses propagation** — this is what makes the model
  interesting rather than a naive reachability walk;
- with no usable fallback, the source node becomes affected and propagation continues.

`buildFailureChains()` then seeds a breadth-first trace from every `SERVICE` node with
`HIGH` or `CRITICAL` criticality, skipping fallback edges, and emits a `FailureChain`
whenever a service reaches a broken dependency. That chain is the artefact you show an
executive: *"this service, through these three hops, cannot rebuild."*

### 14.5 Policy evaluation

`PolicySafetyEvaluator` always adds a system-safety check on the scenario's
classification — passing only `LOGICAL_ONLY` or `LIVE_GUARDED`, and **rejecting
`DRY_RUN_SAFE` as "not an executable safety classification"** (a genuine naming trap:
the value that *sounds* safest is the one refused).

It then evaluates thirteen rule types, including `ALLOWED_ACTION_TYPES`,
`ALLOWED_SCENARIO_IDS`, `TARGETS_APPROVED`, `TARGET_BOUNDARIES`,
`NO_PROHIBITED_CROSS_BOUNDARY`, `APPROVED_LOCAL_ARTIFACTS`, `AUTHORIZED_LOCAL_OPERATOR`,
`LOCAL_IDENTITY`, `SECRETS_KEYS_AVAILABLE`, `BACKUP_AVAILABLE`, `LOCAL_TELEMETRY`,
`SIGNED_ARTIFACTS`, and `CUSTOM_METADATA`.

The crucial distinction: **only rules marked `executionConstraint` can make the run
ineligible.** Other violations are still reported but do not block. The engine
separates *"this is a finding"* from *"this must stop execution"* — and says which is which.

### 14.6 Safe execution and rollback

`SafeScenarioExecutor.run()` enforces, in order: live execution requires
`safetyClassification == LIVE_GUARDED`; requires an approval token; requires an
allowlisted environment. Every adapter call — preflight, execute, verify, rollback,
verify-recovery — runs under `Future.get(timeout)`. **Rollback is always attempted**,
both after failure *and* after live success, walking actions in **reverse order**, with
`verifyRecovery` after each, preserving interrupt status.

`OperationalRedactor` scrubs bearer tokens, `token=`, `password=`, `credential=`,
`authorization=` patterns, and any map key containing those terms or ending in `key`,
from every message and detail map before it reaches a report.

### 14.7 The live Kubernetes adapter

`KubernetesScenarioActionAdapter` supports exactly four actions:
`KUBERNETES_POD_DELETE`, `KUBERNETES_DEPLOYMENT_SCALE_ZERO`,
`KUBERNETES_NETWORK_POLICY_ISOLATE`, `KUBERNETES_DNS_EGRESS_POLICY_REMOVE`.

Its `map(action)` refuses: any action carrying parameters; any scope that is not exactly
one explicit node ID with no selectors; unbound nodes; non-`kubernetes` adapter bindings;
mismatched subscription / tenant / cluster / namespace / resource kind; and **any resource
name containing `prod`**. Subscription, tenant, cluster resource ID, namespace
(`sr-recovery`) and even the **API-server host are compile-time constants** — the adapter
physically cannot address another cluster.

Preflight additionally reads a `sovereign-rescue-target-identity` ConfigMap and requires
exact allowlisted labels, then **caches recovery state** — original replica count and
`resourceVersion`, or the full NetworkPolicy object — before mutating anything.

Rollback mirrors Track A's optimistic-concurrency discipline: deletes use **UID
preconditions**; a deployment is restored only if replicas are still 0, and **refuses to
overwrite a concurrent change**; a NetworkPolicy is recreated only if absent, and refuses
to overwrite a policy that now differs.

### 14.8 Validation

`InputValidator` rejects malformed input before anything executes: schema version must be
`"1.0"`; node and edge IDs must be unique; every edge `from`/`to`/`fallbackNodeId` must
resolve to a real node; scenarios need at least one action, precondition, and success
criterion, plus a valid ISO-8601 positive duration. Kubernetes action types additionally
require `LIVE_GUARDED`, **no** parameters, exactly one explicit node ID, and a bound
adapter binding.

`scripts/validate_contracts.py` enforces repo-level contracts on the checked-in fixtures:
edges reference existing nodes; fallbacks exist and are in-boundary; `crossesBoundary`
matches the target's location; **dimension weights must sum to exactly 1.00**; every hard
gate and dimension needs evidence sources; scenario tripped gates must exist in the
policy pack; every `requirementId` must be defined; and every planted finding needs a
failure chain and a proof source.

### 14.9 The two-cluster AKS demo

`scripts/Invoke-AksE2E.ps1` is the real-Azure credibility demo that drives the engine. It
runs **two AKS clusters** — `aks-sr-original` (namespace `sr-original`) and
`aks-sr-recovery` (namespace `sr-recovery`) — and proves that disruption in one does not
damage the other.

The script is aggressively defensive before it does anything:

- Subscription, tenant, resource group, and both cluster names must match the approved
  Sovereign Rescue resources **case-sensitively** (`-cne`), or it throws.
- Only `sr-original` and `sr-recovery` namespaces are permitted.
- Both kubeconfigs must exist, must match their expected cluster, and **must not resolve
  to the same API server** — a guard against pointing "original" and "recovery" at one
  cluster and declaring success.
- A restricted `recovery-operator.kubeconfig` is generated; the engine runs under that
  identity, not the operator's own.
- Both workloads must be **healthy before** the scenario starts.

It then invokes the shaded jar:

```text
java -jar scenario-engine/target/scenario-engine-0.1.0-all.jar run \
  --graph    scenario-engine/samples/graphs/orders-remediated.yaml \
  --policy   scenario-engine/samples/policies/strict-sovereign.yaml \
  --scenario scenario-engine/samples/live-scenarios/deployment-scale-zero.yaml \
  --output   <results>/recovery-scenario.json \
  --subscription-id <sub> --tenant-id <tenant> \
  --cluster-resource-id /subscriptions/.../managedClusters/aks-sr-recovery \
  --namespace sr-recovery \
  --approval LIVE_GUARDED \
  --timeout-seconds 120
```

So the engine's contract is: **a dependency graph, a sovereignty policy, and a scenario
go in; a JSON recovery report comes out**, under an explicit `LIVE_GUARDED` approval and
a hard timeout. Health of the **original** cluster is sampled *before*, *during*, and
*after* the run, and results land in a timestamped `.aks-results/` directory.

### 14.10 Engine sequence

```mermaid
sequenceDiagram
  autonumber
  actor U as Operator / E2E script
  participant C as SovereignRescueCli
  participant V as InputValidator
  participant D as DisruptionService
  participant G as GraphProjectionEngine
  participant P as PolicySafetyEvaluator
  participant S as SafeScenarioExecutor
  participant A as KubernetesScenarioActionAdapter
  participant K as AKS sr-recovery

  U->>C: run --graph --policy --scenario --approval LIVE_GUARDED
  C->>V: validateAll graph, policy, scenario
  V-->>C: OK or ValidationException, exit code 2
  C->>D: simulate runId, graph, policy, scenario, adapter, context
  D->>G: project graph, scenario
  G-->>D: ProjectionResult, per-phase blast radius and failure chains
  D->>P: evaluate graph, policy, scenario, projection
  P-->>D: PolicySafetyEvaluation, eligible or not

  alt applicable and eligible
    D->>S: run
    loop each ScenarioAction
      S->>A: preflight, verify identity ConfigMap, cache recovery state
      A->>K: read pod, deployment or networkpolicy
      S->>A: execute
      A->>K: delete pod / scale to zero / delete policy, with UID precondition
      S->>A: verify impact
    end
    Note over S,A: live path always rolls back,<br/>reverse order, refusing concurrent overwrites
    S->>A: rollback then verifyRecovery
    A->>K: restore replicas or recreate policy
    S-->>D: ExecutionOutcome plus audit events
  else rejected
    D-->>D: REJECTED audit event
  end

  D-->>C: DisruptionResult
  C-->>U: report JSON plus exit code
```

---

## 15. Track C — `clone-recovery-service` (parallel, not deployed)

An independent Spring Boot service on port **8081** under `/api/clone-recovery`, with 16
endpoints and a 14-value `RunStatus` state machine. It consumes `scenario-engine` as a
Maven dependency — its own POM comments say the engine is *"reused, not reimplemented"*
for the disruption and recovery-attempt stage.

What it does: reads manifests **from disk** (never from a cluster), mocks every external
endpoint to `mock://<id>.clone.local`, and scores similarity across six weighted
categories — image .25, config .25, dependencies .20, data .10, security .10, behaviour
.10 — against a **0.85** threshold, with image and security treated as *critical*
categories. Evidence is sealed with a SHA-256 chain **plus HMAC-SHA256**. Its optional
Ollama client (`phi3:mini`, off by default) may only propose values from an
`AllowlistedActionType` enum.

**Be honest about two things when presenting it:**

1. Its `RunRepository` is a `ConcurrentHashMap` — **state does not survive restart**,
   unlike the platform API's file-backed, lock-guarded, crash-reconciled store.
2. `SafetyCheckService.noSecretValuesCarriedForward` is a **weak check**: it only asserts
   `secretNames != null`. It does not actually verify that no secret values were carried
   forward. Naming a check after a guarantee it does not provide is exactly the failure
   mode this product was built to expose.

---

## 16. The workload under test — `orders-api`

A Java 17 Spring Boot orders service that is **deliberately non-sovereign**, so the
platform has something real to catch. Beyond CRUD it exposes `/dependencies`,
`/evidence`, `/boundary`, an `/admin/disruption-overrides` control (in-memory, cleared on
restart), and seven recovery probes:

| Endpoint | Requirement tested |
| --- | --- |
| `/recovery/provenance` | `ARTIFACT-LOCAL-01` |
| `/recovery/backup`, `/residency`, `/restore` | `DATA-RESIDENCY-01` |
| `/recovery/rebuild` | `REBUILD-VIABILITY-01` |
| `/recovery/rollout` | `OPERATOR-IDENTITY-01` |
| `/recovery/secrets` | `SECRET-ROTATION-01` |

It keeps its **own** SHA-256 hash-chained ledger (genesis = 64 zeros, 5-minute live TTL)
— separate from the platform's.

Its planted flaws, which are the point: public Docker Hub base images; external
`container-registry`, `package-feed`, `identity-provider`, and `telemetry-collector`
dependencies; `fail-readiness-on-critical-run-dependency: false`; a local-filesystem
backup path; and an in-memory H2 default.

---

## 17. Deployment topology and infrastructure

| Path | Contents |
| --- | --- |
| `k8s/base` | Namespaces `sovereign` and `external`. |
| `k8s/disruption` | `deny-external-egress`, `block-telemetry`, `revoke-external-operator`. |
| `k8s/aks/overlays/{original,recovery}` | Namespaces `sr-original` / `sr-recovery`. |
| `k8s/platform-demo` | Namespace `sovereign-demo`: ui, api, orders-api, postgres, local-registry, prometheus. |

**Bicep** provisions VNet + NSG, ACR with a private endpoint, Key Vault, Postgres
Flexible Server, Storage, a managed identity, and AKS with a federated credential for
`system:serviceaccount:sovereign:orders-api`. The `denyInternetEgress` parameter flips
the NSG rule and disables public network access on ACR, Key Vault, and Storage — this is
how exclusion is actually produced.

**Scripts:** `Prepare-AksImage.ps1` (immutable tags `git-<40hex>` / `sha256-<64hex>`),
`Deploy-AksWorkloads.ps1`, `Invoke-AksE2E.ps1`, `Remove-AksWorkloads.ps1`,
`Test-AksPrerequisites.ps1`, `validate_contracts.py`.

---

## 18. CI

`.github/workflows/build-and-validate.yml` runs seven jobs:

| Job | What it covers |
| --- | --- |
| `app` | `orders-api` on **JDK 17** |
| `clone-recovery` | JDK 21 |
| `platform` | JDK 21 **+ Node 22** — API tests, `node --test`, `oxlint`, Playwright, `vite build` |
| `image` | GHCR container build |
| `infra` | Bicep — **warnings are fatal** |
| `manifests` | `kubeconform` + PowerShell tests |
| `contracts` | `validate_contracts.py` |

> **Operational note.** CI currently shows red on every branch *including `main`*, failing
> within seconds, because hosted runners are disabled enterprise-wide. That is an
> environment condition, not a code signal. Local verification is authoritative: the last
> full local pass was `node --test` 9/9, `oxlint` clean apart from one pre-existing
> `PlatformContext.jsx:35` warning, Playwright 8 passed / 1 skipped, and `vite build` OK.

---

## 19. Running it end to end

```powershell
# Terminal 1 - platform API on 127.0.0.1:8090
mvn -B -f app/sovereign-rescue-api/pom.xml spring-boot:run

# Terminal 2 - dashboard on 5173, proxying /api to 8090
cd app/sovereign-rescue-dashboard
npm install
npm run dev
```

Defaults are safe: `liveEnabled=false`, `clusterReadEnabled=false`, `ollamaUrl=""`.
Out of the box you get the **simulated** path — capped at 70 confidence, no cluster
contact. Live runs require editing `rescue.targets`, setting `rescue.live-enabled=true`,
annotating the target Deployment with `sovereign-rescue.io/allow-disruption=true`, and
supplying explicit approval. Every one of those is a deliberate speed bump.

---

## 20. Honest limitations

State these before someone finds them.

1. **Data integrity is never proven.** Every live run records
   `application-data-integrity = UNKNOWN`. The platform proves a pod returned, not that
   its data is correct.
2. **Discovery sees declared dependencies only.** Hidden runtime traffic — a hardcoded IP
   in compiled code, a dynamically constructed URL — is invisible. The UI says so.
3. **Confidence is bounded by method, permanently.** A static import can never exceed 50.
   There is no configuration that raises it.
4. **Evidence expires in an hour.** Yesterday's proof is not today's proof.
5. **Track C is not the product.** `clone-recovery-service` is an unwired parallel design
   with non-durable storage and at least one check weaker than its name implies (§15).
6. **One unverified code path remains.** `model.js#reportText()` dereferences
   `workload.dependencies` without a guard while guarding `warnings`, `evidence`,
   `events`, and `advisor.actions` with `?? []`. Reachability was never established, so
   it was **deliberately left unfixed** rather than "fixed" speculatively — consistent
   with the prove-before-you-fix rule in `.github/skills/sovereign-rescue-anomaly-sweep/`.

---

## 21. The thirty-second version

> Sovereign Rescue asks a question a green compliance dashboard cannot answer: *if this
> application had to recover right now, inside a closed national boundary, would it?*
> It onboards a real Kubernetes Deployment, maps what that Deployment declares it depends
> on, then — behind eight safety guards, on a non-production target that has explicitly
> opted in — breaks the image the workload needs and watches. It records what it actually
> saw as hash-sealed, hour-limited evidence whose confidence is capped by how it was
> obtained: 50 if it only read a file, 70 if it only simulated, 100 only if it truly broke
> something and watched it come back. It rolls back under optimistic concurrency,
> quarantines anything it could not restore, refuses to send evidence anywhere but
> loopback, and rejects AI output that does not cite real evidence IDs. Where it cannot
> know — data integrity, hidden dependencies — it writes `UNKNOWN`. The entire system is
> one invariant made mechanical: **never state more confidence than the evidence supports.**
