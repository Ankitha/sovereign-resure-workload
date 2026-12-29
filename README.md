# Sovereign Rescue - evidence-backed recovery assurance

Most sovereignty checks answer *is my data in region?* Sovereign Rescue answers the
harder question: **if everything outside the boundary stopped answering right now,
could this workload actually recover?**

It is a generic Kubernetes onboarding platform. Point it at any application through
Kubernetes manifests or configured cluster discovery - no application code changes -
and it holds that workload's dependencies, recovery objectives, validation runs,
evidence and reports together. A deliberately imperfect Java reference workload ships
alongside as a specimen with hidden cross-boundary dependencies to practise on.

The React UI has six tabs: **Workloads, Dependency Map, Recovery Validation, Evidence
Center, AI Rescue and Executive Report**. **MISSION MODE** hides administrative
onboarding for a five-tab recovery demonstration. Application names and scores come
from the workload you onboarded, never from workload-specific mock JSON.

The platform reports `RECOVERY_OBSERVED` and never `READY`. That distinction is the
whole product: recovery is something you watch happen, not something you declare.

**Short on time?** Open `deliverables/video/sovereign-rescue-player.html` and press
Play, or read the
[executive deck](deliverables/presentation/Sovereign-RESCUE-Executive-Presentation.pptx).

---

## Contents

- [**How it works — the story version**](docs/HOW-IT-WORKS.md) — start here, no jargon required
- [**Architecture reference**](docs/ARCHITECTURE.md) — full component and sequence diagrams, pin-to-pin
- [Start the platform locally](#start-the-platform-locally)
- [The six tabs](#the-six-tabs)
- [What the platform proves (and what it does not)](#what-the-platform-proves-and-what-it-does-not)
- [Why this exists](#why-this-exists)
- [The demo story](#the-demo-story)
- [The trap this repo is designed to catch](#the-trap-this-repo-is-designed-to-catch)
- [Layout](#layout)
- [Deliverables - the film and the decks](#deliverables---the-film-and-the-decks)
- [The reference workload](#the-reference-workload)
- [Logical disruption scenario engine](#logical-disruption-scenario-engine)
- [Clone-based recovery workflow](#clone-based-recovery-workflow-clone-recovery-service)
- [Running it on Kubernetes and Azure](#running-it-on-kubernetes-and-azure)
- [What is real and what is not](#what-is-real-and-what-is-not)
- [Contract validation](#contract-validation)

---

## Start the platform locally

Prerequisites: Java 21, Maven, Node.js 22.12+ and npm. Kubernetes and Ollama are
optional for static onboarding/simulation and required for their respective live
execution/model capabilities.

```powershell
# Terminal 1, from the repository root
mvn -f app\sovereign-rescue-api\pom.xml spring-boot:run

# Terminal 2
Set-Location app\sovereign-rescue-dashboard
npm ci
npm run dev
```

Open **http://localhost:5173**. The UI proxies `/api` to the Java platform service
on port **8090**. Start with **Add Workload -> Static import workspace**, import
your Deployment YAML, and run a labelled simulation. Data is persisted by the API,
not held in hardcoded frontend inventory.

Helm and Git onboarding accept **locally rendered Kubernetes manifests** plus source
provenance. They do not execute uploaded chart templates or fetch arbitrary repositories.
Live discovery and execution use operator-configured cluster/namespace allowlists.
See the [API configuration and safety contract](app/sovereign-rescue-api/README.md),
[UI guide](app/sovereign-rescue-dashboard/README.md), and
[opt-in AKS demo runbook](k8s/platform-demo/README.md).

---

## The six tabs

The UI is one continuous recovery journey rather than six separate dashboards. Each
tab reads whichever workload you onboarded, so none of them carry an application
name in the source.

| Tab | The question it answers |
|-----|-------------------------|
| **Workloads** | What has been onboarded, who owns it, and what are its RTO and RPO objectives? |
| **Dependency Map** | What does this workload actually depend on, and which of those cross the sovereign boundary? |
| **Recovery Validation** | Baseline -> Disruption -> Recovery Attempt -> Results -> Retest. |
| **Evidence Center** | What was observed, when, and how far can that observation be trusted? |
| **AI Rescue** | What broke, why, what does it cost, and what is the proposed fix? |
| **Executive Report** | Is this recoverable, and what can be shown to a leader as proof? |

**MISSION MODE** hides the Workloads tab and leaves the five demonstration tabs,
landing on the Dependency Map. Onboarding is administrative; the recovery argument
is what an audience came to see. Toggling it back out returns to Workloads.

Legacy routes (`/boundary`, `/graph`, `/scenarios`, `/timeline`, `/scores`,
`/compare`) redirect into the six tabs, so older bookmarks still resolve.

The per-tab detail lives in the
[UI guide](app/sovereign-rescue-dashboard/README.md); the contract behind it lives in
the [API README](app/sovereign-rescue-api/README.md).

---

## What the platform proves (and what it does not)

Static declarations, simulations and live Kubernetes observations remain separate.
Scores are evidence-derived percentages, not fixed presentation targets. Missing
measurements stay unmeasured. AI recommendations come from the configured Ollama
service; an unavailable model fails explicitly. A successful, unexpired live retest can
export a **deployment recovery observation certificate** scoped to its image rollout,
not full application recovery, registry independence, data integrity or accreditation.
The API reports `RECOVERY_OBSERVED`, never `READY`. Live retests are reversible
exercises that restore the original image even after success; promote permanent
manifest fixes separately.

The live demo focuses on approved deployment image-recovery validation. It does not
claim generic recovery coverage for every backup, identity, storage, operator or
monitoring failure of every Kubernetes resource kind. The default is **no live mutation**.
Kubelet registry pulls are node traffic, so an ordinary pod NetworkPolicy is not
presented as proof of registry isolation.

This is a single-operator product foundation. Authentication/tenant isolation,
production audit retention, shared highly available persistence and independent
attestation remain deployment/product hardening work. Do not expose the API publicly.

---

## Why this exists

Most "sovereignty" checks answer *is my data in region?*. That is the easy
half. The hard half is:

> If the external cloud stopped answering right now, could I still serve
> traffic, rebuild the image, patch the deployment, and restore the database?

You cannot answer that from configuration alone. You have to break something
and watch. This repo makes that safe, repeatable and evidence-producing.

---

## The demo story

```
  1. BASELINE      deploy as-is, everything green, looks compliant
  2. DISRUPT       cut the external boundary
  3. OBSERVE       the app self-reports exactly what broke and why
  4. REMEDIATE     apply the sovereign overlay
  5. RERUN         same disruption, now survivable
```

Steps 1 and 5 use the *same* scenario file. The only thing that changes is the
workload. That is the whole point.

---

## The trap this repo is designed to catch

A pod can restart successfully from a **node-cached image**. The restart proves
temporary survivability. It proves *nothing* about rebuild independence, and
scoring it as such is the single most likely way to produce a confidently wrong
verdict.

Mitigations baked in:

- `imagePullPolicy: Always` on the deployment — forces a real registry pull.
- Scenario 1 explicitly redeploys rather than restarting.
- `runtime-survivability` and `rebuild-independence` are separate dimensions
  and one may never be used as evidence for the other.

---

## Layout

```
The platform
  app/sovereign-rescue-api/        Java 21 service: onboarding, dependency discovery, scoped
                                   validation, evidence persistence, Ollama advice (port 8090)
  app/sovereign-rescue-dashboard/  React UI; six recovery-journey tabs and MISSION MODE (port 5173)

Supporting engines
  scenario-engine/                 Java 21 logical disruption scenario engine and sample inputs
  app/clone-recovery-service/      Clone-based recovery workflow: capture -> clone -> similarity ->
                                   baseline -> safety -> disruption test -> evaluation ->
                                   AI-suggested fix -> retest -> sealed evidence (port 8081)

The reference workload
  app/orders-api/                  Spring Boot workload; self-declares and probes its own deps
  graph/                           Dependency graph + machine-readable sovereign policy pack
  scenarios/                       Three executable disruption scenarios

Infrastructure and operations
  k8s/base/                        Baseline manifests - contains the planted blockers
  k8s/disruption/                  Failure injectors (NetworkPolicy, RBAC revocation)
  k8s/overlays/                    The remediated variant
  k8s/platform-demo/               Opt-in Kubernetes/AKS demo deployment and safety runbook
  k8s/aks/                         Guarded two-cluster original-and-clone workflow
  infra/bicep/                     Two boundaries (sovereign + external) as IaC
  docker/ollama/                   Optional locally hosted model for AI advice
  scripts/                         Local cluster bring-up, scenario runner, contract validator

Narrative
  deliverables/                    The film, the executive deck and the idea deck
```

---

## Deliverables - the film and the decks

`deliverables/` carries the narrative package, for the audience that will watch the
argument rather than run it.

| I want to... | Open |
| :--- | :--- |
| **Watch the film** | `deliverables/video/sovereign-rescue-player.html` - press Play. Self-contained; no build, no network. |
| **Present it live** | The same file with `Presenter mode: ON`, and read from the teleprompter. |
| **Show the executive deck** | `deliverables/presentation/Sovereign-RESCUE-Executive-Presentation.pptx` - 8 slides, 16:9. |
| **Pitch the idea** | `deliverables/presentation/sovereign-rescue-idea.pptx`, or send the fixed-layout `sovereign-rescue-idea.pdf`. |
| **Read the script** | `deliverables/scripts/voiceover-transcript.md` |
| **Hand it to an editor** | `deliverables/storyboard/timecoded-storyboard.md` + `deliverables/video/shot-list.md` |

The executive deck is a build artifact. Edit
`deliverables/presentation/generate_presentation.py` and re-run it; editing the
`.pptx` by hand is lost on the next build. `preview_deck.py` audits the result for
uncoloured runs and low-contrast text before it ships, because a deck whose body
text renders black on a dark card is worse than no deck.

Full index:
[`deliverables/SOVEREIGN-RESCUE-CINEMATIC-PACKAGE.md`](deliverables/SOVEREIGN-RESCUE-CINEMATIC-PACKAGE.md).

---

## The reference workload

The Orders API, scenario engine and clone-recovery microservice remain independently
buildable Maven modules. They exist to give the platform a repeatable specimen with
hidden cross-boundary dependencies to find. They are no longer the identity hardcoded
into the UI - onboard your own workload and these sections become a worked example
rather than the product.

### The three planted blockers

These are intentional. Do not "fix" them in `k8s/base/`.

| ID | What it looks like | What it actually is |
|----|--------------------|---------------------|
| **PF-1** | Image is in the sovereign ACR | The *base* image is Docker Hub. The dependency is transitive, so a one-hop scan of the deployment manifest misses it. `imagePullPolicy: Always` makes this bite on a real redeploy. |
| **PF-2** | A `sovereign-operator` ServiceAccount exists | It only has `get/list/watch`. Only `external-operator` can `patch`/`delete`. The boundary looks staffed and is not. |
| **PF-3** | Backups are in-boundary and recent | `lastRestoreTestDays: 190` and evidence level `declared`. High score, collapsed confidence. Nobody has ever proven a restore works. |

Each one has a written `expectedFailureChain` in `graph/orders-api.graph.json`.
Treat that array as golden test data for the scoring engine.

### Orders API endpoints

The app is the evidence source. It reports on itself.

| Endpoint | Answers |
|----------|---------|
| `GET /orders`, `POST /orders` | The critical user journey. If this fails, runtime survivability failed. |
| `GET /orders/{id}`, `PUT /orders/{id}`, `DELETE /orders/{id}` | Full CRUD so a disruption/recovery demo can show reads, updates, and deletes surviving (or failing) alongside creation. |
| `GET /dependencies` | Live probe of all 7 declared deps + per-job viability (`run` / `observe` / `rebuild` / `recover`). **Primary integration point for the scoring engine.** |
| `GET /boundary` | Declared boundary config and which deps cross it. |
| `GET /evidence` | Append-only, SHA-256 sealed evidence ledger. |
| `GET /recovery/provenance` | Where the running image actually came from. Catches PF-1. |
| `POST /recovery/backup` | Write a backup to the configured path. Catches PF-3. |
| `POST /recovery/restore` | Restore the most recent backup and flag any rows tagged with a foreign boundary. |
| `GET /recovery/residency` | Row count outside the boundary. |
| `GET /recovery/rebuild` | Is the `rebuild` job currently viable given the registry/package-feed dependencies? |
| `POST /recovery/rollout` | Identity-provider-gated recovery action; blocked if the identity provider is unreachable. |
| `GET /recovery/secrets` | Can the workload still read its runtime secret from the declared secret store? |
| `GET /actuator/health/readiness` | Includes the `sovereignBoundary` indicator. |

### Disruption override API -- showcasing failure scenarios locally

`app/orders-api` also exposes a local, in-memory disruption-override API so any declared
dependency's reachability can be overridden on demand, without a live cluster. Every other
endpoint (`/dependencies`, `/actuator/health/readiness`, every `/recovery/*` endpoint) reads
through the same probe service, so one override call immediately propagates everywhere:

| Endpoint | Effect |
|----------|--------|
| `GET /admin/disruption-overrides` | List all currently active overrides. |
| `POST /admin/disruption-overrides/{dependencyId}` | Force a dependency `reachable`/unreachable (body: `{"reachable": false, "observation": "...", "note": "..."}`). |
| `DELETE /admin/disruption-overrides/{dependencyId}` | Clear the override for one dependency, restoring live probing. |
| `DELETE /admin/disruption-overrides` | Clear every active override. |

Example -- simulate the identity provider going down and watch `/recovery/rollout` and
readiness react:

```bash
curl -X POST localhost:8080/admin/disruption-overrides/identity-provider \
  -H 'Content-Type: application/json' \
  -d '{"reachable": false, "observation": "simulated-rbac-revoked"}'

curl -X POST localhost:8080/recovery/rollout        # now 503, blocked
curl localhost:8080/actuator/health/readiness        # identity-provider now blocks "run"

curl -X DELETE localhost:8080/admin/disruption-overrides/identity-provider   # restore
```

Probe semantics worth knowing:

- **Any** HTTP response counts as reachable — including 401 and 404. We are
  testing the network path, not authorization.
- Evidence **inverts** for external dependencies. External + unreachable is a
  **PASS**, because the boundary is holding. External + reachable is a FAIL.

---

## Logical disruption scenario engine

The self-contained Java 21 engine in `scenario-engine/` validates dependency
graphs, sovereign policies, and disruption scenarios, then projects their
logical impact without mutating Azure, AKS, or any other infrastructure. It
does not score recovery or decide overall sovereign recoverability. See
`scenario-engine/README.md` for its architecture, input model, output contract,
safety guarantees, and complete 26-scenario catalog.

From the repository root in Windows PowerShell:

```powershell
Push-Location scenario-engine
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
Pop-Location
```

---

## Clone-based recovery workflow (`clone-recovery-service`)

A Java 21 / Spring Boot microservice under `app/clone-recovery-service/` that implements the
end-to-end **clone-based recovery workflow**: instead of ever disrupting the real, running
`orders-api`, it captures a read-only snapshot of it, builds an isolated *clone* with all
external endpoints mocked and no secrets carried over, checks the clone is similar enough to
be a valid stand-in, runs a human-approved disruption/recovery test **only against the
clone**, evaluates the result with deterministic rules, offers a grounded and allowlisted
AI-suggested fix, re-runs an identical retest after human approval, and finally seals
tamper-evident, signed evidence of everything that happened. The original application is
never touched at any point.

It follows a microservices architecture with strict separation of responsibility: it is a
standalone Maven module with its own `pom.xml`, and internally every stage of the workflow
(capture, clone, similarity, safety, recovery, evaluation, suggestion, report, and the
orchestration/web layers that tie them together) lives in its own Java package with a single
service class doing that one job. It reuses the sibling `scenario-engine` module for the
actual "what breaks and what recovers" projection rather than duplicating that logic, always
through `scenario-engine`'s no-op `LogicalSimulationAdapter` so no infrastructure -- real or
cloned -- is ever mutated.

### The stages

| # | Stage | What happens |
|---|-------|--------------|
| 1 | Capture | Read-only capture of the original app from `k8s/base/*.yaml` (image, config, dependency list). No secret values are read, only secret *names*. |
| 2 | Clone | An isolated `CloneSnapshot` is created: every external dependency endpoint is replaced with a `mock://` address; no secret values are copied. |
| 3 | Similarity | The clone is scored against the original across 6 weighted categories (image, configuration, dependencies, data-structure, security, behaviour). Image and security are critical categories -- any mismatch there blocks the run regardless of the weighted average. |
| 3.5 | Baseline (before disruption) | The clone is run once through the real recovery pipeline with a synthetic scenario that applies no disruption at all, capturing a genuine "before disruption" evidence confidence score and recovery readiness score -- computed by the exact same deterministic logic as the disrupted and post-remediation stages, not fabricated. |
| 4 | Safety + approval | Hard-gate checks (clone is isolated, no forbidden material, no secret values, cleanup plan exists) must pass, then a human must explicitly approve before any test runs. |
| 5 | Recovery test | A disruption + recovery attempt runs **only against the clone**, via `scenario-engine`'s logical, non-mutating simulation. |
| 6 | Evaluation | Deterministic-only scoring (no AI) decides `PASS`, `CONDITIONAL_PASS`, or `BLOCKED` from recovery readiness and evidence confidence. |
| 7 | Suggest fix + retest | If not `PASS`, a rule-based, grounded AI suggests one allowlisted, reversible fix (e.g. add a fallback route), citing the evidence it used. A human must approve it before the fix is applied to the clone and the **identical** scenario is retested -- same scenario id, timeout, health checks and scoring rules, only the approved fix differs. |
| 8 | Seal + report | All run artifacts are hash-chained and HMAC-signed into a `SealedEvidencePackage`, and a `FinalReport` states plainly that the original was never touched, and shows the evidence/recovery scores before disruption, after disruption, and after remediation side by side. |

Every score in the JSON API and sealed report (clone similarity, recovery readiness, evidence
confidence) is expressed as a **percentage** (e.g. `"87.5%"`), not a raw 0.0-1.0 decimal.
Internally, thresholds and comparisons still use the 0.0-1.0 fraction; only the outward-facing
representation is percentage-formatted, by a Jackson serializer applied at the API boundary.



### Prerequisites

- JDK 21
- Maven 3.9+ (or the wrapper, if added)

### Build

From the repository root, build `scenario-engine` first since `clone-recovery-service`
depends on it as a Maven artifact:

```bash
mvn -pl scenario-engine,app/clone-recovery-service -am install
```

(The root `pom.xml` is a build-order aggregator only, not a shared parent POM -- each module
keeps its own independent Spring Boot / library parent, so the two stay genuinely
independent microservices.)

### Run

```bash
cd app/clone-recovery-service
mvn spring-boot:run
```

The service starts on **port 8081** (`server.port` in `application.yml`) with actuator
health/info exposed at `/actuator/health` and `/actuator/info`.

### REST API

Base path: `/api/clone-recovery`. Every endpoint is a thin wrapper over one workflow stage;
all business logic and every gate (similarity, safety, human approval) lives in
`CloneRecoveryOrchestrator`, not in the controller.

| Method & path | Stage |
|---|---|
| `POST /runs` | Create a new run |
| `GET /runs` | List all runs |
| `GET /runs/{runId}` | Get one run's full state |
| `POST /runs/{runId}/capture` | Stage 1: capture (`{ "applicationId": "orders-api", "manifestDirectory": "<optional>" }`) |
| `POST /runs/{runId}/clone` | Stage 2: create the clone |
| `POST /runs/{runId}/similarity` | Stage 3: check similarity (throws if blocked) |
| `POST /runs/{runId}/baseline` | Stage 3.5: capture the before-disruption baseline evidence/recovery score |
| `POST /runs/{runId}/safety` | Stage 4a: run safety checks |
| `POST /runs/{runId}/approve-test` | Stage 4b: approve the test (`{ "approver": "...", "note": "..." }`) |
| `POST /runs/{runId}/test` | Stage 5: run the recovery test against the clone |
| `POST /runs/{runId}/evaluate` | Stage 6: deterministic evaluation |
| `POST /runs/{runId}/suggest-fix` | Stage 7a: AI-suggested, allowlisted fix |
| `POST /runs/{runId}/approve-fix` | Stage 7b: approve the fix (`{ "approver": "...", "note": "..." }`) |
| `POST /runs/{runId}/retest` | Stage 7c: apply the fix and retest identically |
| `POST /runs/{runId}/report` | Stage 8: seal evidence and produce the final report |
| `POST /runs/automated` | Convenience: runs all stages automatically, auto-approving both gates (`{ "applicationId": "orders-api", "approver": "demo", "manifestDirectory": "<optional>" }`) -- useful for a quick end-to-end demo |

`GET /runs/{runId}` returns the full run, including `baselineEvaluation` (before disruption),
`firstEvaluation` (after disruption, before any fix), and `finalEvaluation` (after AI-suggested
remediation and retest, or unchanged if the first attempt already passed) -- so a single call
shows all three evidence/recovery scores, in percentage, side by side.

Example one-shot demo run:

```bash
curl -X POST http://localhost:8081/api/clone-recovery/runs/automated \
  -H "Content-Type: application/json" \
  -d '{"applicationId":"orders-api","approver":"demo-user"}'
```

### Configuration (`application.yml`)

All defaults live under the `clone-recovery.*` prefix, e.g.
`clone-recovery.default-manifest-directory` (default `../../k8s/base`),
`clone-recovery.similarity.pass-threshold` (default `0.85`),
`clone-recovery.evaluation.pass-recovery-readiness-threshold` (default `0.8`), and
`clone-recovery.report.signing-key` (the HMAC key used to sign sealed evidence -- override
this in any real deployment).

### Stage 7 remediation: rule-based by default, optional local SLM assist

`POST /runs/{runId}/suggest-fix` is served by `AiSuggestionService`, which is **always**
grounded and rule-based: every suggestion cites the specific evidence it was based on, is
drawn from a closed allowlist of reversible, configuration-level actions
(`AllowlistedActionType`), and never overrides a score or decision -- those come only from
`EvaluationService`. This works fully offline with no model involved.

Optionally, an `OllamaRemediationClient` can consult a small, locally-hosted language model
(served by [Ollama](https://ollama.com), typically the `ollama/ollama` Docker container under
`docker/ollama/docker-compose.yml`) to help pick which allowlisted action fits best. It is
disabled by default, and even when enabled it is only ever an advisor:

- It is asked to return exactly one JSON object naming one `AllowlistedActionType`. Anything
  outside that closed list is rejected before it ever reaches the caller.
- Any failure -- disabled, unreachable, timeout, malformed response, or an unlisted action --
  falls straight back to the deterministic rule-based action; nothing ever blocks on the model.
- It never computes or overrides a score or decision.

To enable it:

```bash
# 1. Start Ollama in Docker and pull a small model.
docker compose -f docker/ollama/docker-compose.yml up -d
docker exec -it sovereign-rescue-ollama ollama pull phi3:mini

# 2. Point clone-recovery-service at it.
REMEDIATION_OLLAMA_ENABLED=true \
REMEDIATION_OLLAMA_BASE_URL=http://localhost:11434 \
REMEDIATION_OLLAMA_MODEL=phi3:mini \
  mvn -pl app/clone-recovery-service spring-boot:run
```

Relevant properties (all under `clone-recovery.remediation.ollama.*`, also overridable via
the `REMEDIATION_OLLAMA_*` environment variables above): `enabled` (default `false`),
`base-url` (default `http://localhost:11434`), `model` (default `phi3:mini`), `timeout-ms`
(default `15000`).

### Known limitations (by design, for this demo environment)

- **Image digest** is a deterministic hash of the image reference string, not a real
  container-registry digest lookup (no live registry access in this environment).
- **Recovery timing** is derived deterministically from whether the RECOVER phase resolves
  cleanly (`scenario-engine` performs a logical projection, not real timing), not measured
  from a live system.
- A live, infrastructure-mutating adapter (e.g. one that actually redeploys a Kubernetes
  clone) is explicitly out of scope, matching `scenario-engine`'s own logical-only design --
  this service only ever runs the safe, no-op `LogicalSimulationAdapter`.

---

## Running it on Kubernetes and Azure

### Local (kind)

```bash
./scripts/local-up.sh
kubectl apply -f k8s/base/
./scripts/run-scenario.sh scenarios/01-external-isolation-redeploy.yaml
```

kind is configured with `disableDefaultCNI: true` and Calico. This is not
optional — the default kind CNI does not enforce NetworkPolicy, so scenarios 1
and 3 would silently pass while doing nothing.

### Azure

```bash
az deployment sub create \
  --location westeurope \
  --template-file infra/bicep/main.bicep \
  --parameters infra/bicep/main.parameters.json
```

`denyInternetEgress` is a first-class parameter. Setting it to `true` flips the
NSG rule and applies the same isolation at the infra layer instead of the k8s
layer. The two-layer design is intentional: it lets you show that the finding
is a property of the workload, not an artifact of how you injected the failure.

### Verified two-cluster AKS workflow

`k8s/aks` and the PowerShell scripts under `scripts/` provide the guarded
original-and-clone workflow for the existing Azure environment:

| Purpose | Approved target |
|---|---|
| Subscription | `Visual Studio Enterprise Subscription` (`04ca2a8f-1dc9-41de-8903-57451cbefe1a`) |
| Resource group | `rg-sovereign-rescue` in Sweden Central |
| Original | `aks-sr-original`, namespace `sr-original` |
| Disruption clone | `aks-sr-recovery`, namespace `sr-recovery` |
| Registry | `acrsrprilnu01.azurecr.io` |

The original cluster can receive the workload and health reads, but the live
adapter rejects it as a disruption target. Live actions require the exact
recovery cluster resource ID, namespace, resource binding, and per-run approval.
Both namespaces use independent generated credentials and deterministic demo
records; no Secret or application state is copied from the original.

The recovery namespace is default-deny and explicitly permits only CoreDNS and
labelled same-namespace application traffic. This is Azure Network Policy
isolation, not a physical air gap: AKS control-plane, node, and kubelet ACR pull
traffic remain outside Kubernetes `NetworkPolicy`.

Deployment requires `kubelogin` and converts each separately generated
kubeconfig to non-interactive Azure CLI authentication. Sign in to the exact
approved tenant and subscription with `az login` before running the workflow;
admin credentials and AKS local accounts are not used.
Port-forward health polling shares the manifest's 10-second boundary-aware
readiness budget and remains capped below the 300-second rollout bound.

Repository-only validation:

```powershell
.\scripts\Test-AksPrerequisites.ps1
.\scripts\Prepare-AksImage.ps1
```

The first command is read-only. The second builds locally unless `-Push` and its
explicit push approval are supplied. Azure mutations remain separate,
deliberately gated steps:

```powershell
.\scripts\Prepare-AksImage.ps1 -Push `
  -PushApproval PUSH-IMMUTABLE-IMAGE

.\scripts\Deploy-AksWorkloads.ps1 -ImageTag git-<40-hex-commit> `
  -Approval DEPLOY-AKS-WORKLOADS

.\scripts\Invoke-AksE2E.ps1 -Approval RUN-RECOVERY-SCENARIO
```

`Invoke-AksE2E.ps1` verifies distinct kubeconfigs, checks original health before,
during, and after the recovery-only run, and writes secret-free JSON under
`.aks-results`. Rollback is performed by the Java adapter and reinforced by the
wrapper's recovery check. Cleanup is namespace-only and requires the exact
confirmation documented in `k8s/aks/README.md`; it never deletes clusters,
registries, resource groups, or subscription resources.

### Build

There is no local JDK requirement:

```bash
docker build -t orders-api:baseline app/orders-api                  # external
docker build -f app/orders-api/Dockerfile.sovereign \
  --build-arg SOVEREIGN_REGISTRY=<acr>.azurecr.io \
  -t orders-api:sovereign app/orders-api                            # remediated
```

The sovereign Dockerfile pins a Maven mirror with `mirrorOf=*` so that a
missing artifact **fails loudly** rather than quietly falling back to Maven
Central and producing a false pass.

---

## What is real and what is not

Be honest about this in the demo; the judges will ask.

**Real:** the Bicep deploys real Azure resources. The NetworkPolicies really do
block traffic. The probes really do hit the network. The evidence ledger is
really hash-sealed. The image provenance check really reads the running image.

**Synthetic:** backup age and last-restore-test are configured values, not read
from a live Azure Backup API. The Azure Monitor IP ranges in the telemetry
NetworkPolicy are illustrative. The external "boundary" is a second resource
group, not a genuinely separate sovereign cloud.

---

## Contract validation

```bash
python scripts/validate_contracts.py
```

The graph, the policy pack and the scenarios are three files that must agree.
When they drift, the engine produces confident nonsense instead of an error.
CI runs this on every push.
