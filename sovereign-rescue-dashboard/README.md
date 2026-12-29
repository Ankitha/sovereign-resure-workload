# Sovereign Rescue platform UI

React + JavaScript frontend for the independent Java `sovereign-rescue-api`.
Application names, dependencies, objectives, evidence, recommendations and reports
come from the selected onboarded workload. There is no fixed workload inventory or
canned score sequence in the UI.

## Run locally

Prerequisites: Node.js 22.12+ (or a supported newer Node version), Java 21 and Maven.
From the repository root, start the platform API in one terminal:

```powershell
mvn -f app\sovereign-rescue-api\pom.xml spring-boot:run
```

In another terminal:

```powershell
Set-Location app\sovereign-rescue-dashboard
npm ci
npm run dev
```

Open `http://localhost:5173`. Vite proxies `/api` to `http://localhost:8090`.
Set `RESCUE_API_URL` before starting Vite if the API is at another address.
An unavailable API produces a visible connection error; the UI does not silently
replace real data with demo fixtures.

## Six-tab workflow

| Tab | Purpose |
| --- | --- |
| Workloads | Inventory and five-step onboarding: cluster, namespace, import, discovery, initial scorecard |
| Dependency Map | Declared sovereign boundary, search, zoom, critical recovery dependencies and predicted blast radius |
| Recovery Validation | Baseline/disruption/results timeline, observed scores, approved fix and retest |
| Evidence Center | Workload-isolated history, search, raw observations, hashes and provenance |
| AI Rescue | Configured Ollama model's evidence-linked root cause, remediation and retest plan |
| Executive Report | Before/after percentages, risk and compliance scope, PDF and evidence export |

**MISSION MODE** hides Workloads and guards that administrative route while enabled,
leaving five presentation tabs. Technical configuration, discovery limitations, score
interpretation and the detailed ledger live in expandable sections/drawers.

## Onboarding without a live cluster

1. Select **Add Workload** and **Static import workspace**.
2. Enter the resource namespace and environment.
3. Enter any application name, owner, criticality, RTO and RPO; import YAML.
4. Review discovered image, service, storage, secret-reference, RBAC and endpoint assumptions.
5. Save the initial scorecard, then run a **Simulation**.

Helm imports accept **rendered manifests**, not chart archives. Run
`helm template <release> <chart> --namespace <namespace>` locally and upload its YAML.
Git imports similarly accept checked-out/rendered manifests plus a repository/commit
reference for provenance. The server does not execute arbitrary templates or fetch
user-supplied repository URLs. Existing cluster-object discovery requires operator-configured
connections; use the API and Kubernetes demo runbooks for the exact controls.

The graph represents declared dependencies. It is not a packet-level network map,
a transitive image provenance scanner, or proof of data residency. Unknowns are
visible instead of silently assigned to the sovereign boundary.

## Evidence and AI semantics

- Readiness/confidence are displayed as percentages from the Java API.
- Missing measurements say **Not measured**, never zero or a fabricated pass.
- Simulated evidence is labelled and cannot issue a live proof certificate.
- The browser never computes an improved recovery score when a fix button is clicked.
- Only a completed, unexpired `RECOVERY_OBSERVED` live retest can export a **deployment
  recovery observation certificate**. This records an image rollout, not full application
  recovery, registry independence, application/data integrity or RPO. The API never emits `READY`.
- Live fixes are reversible exercises: the original image is restored even after success.
  Promoting permanent manifest changes remains a separate operator action.
- Evidence hashes are not digital signatures or independent attestations.
- Ollama failures are displayed explicitly. No canned response is labelled AI.
- A recovery test does not certify FedRAMP, NIS2, IL5/IL6, backup integrity or RPO.

## Checks and production build

```powershell
npm test
npm run lint
npx playwright install chromium
npm run test:browser
npm run build
```

Browser tests use **test-only API fixtures** to exercise onboarding, workload isolation,
simulation/retest approval, model errors, mission navigation and all six pages at
390px, 768px and 1440px. These checks are UI regression evidence, not AKS recovery evidence.

Build output is `dist`. The Dockerfile/Nginx configuration serves the SPA and proxies
the API. See [`../../k8s/platform-demo/README.md`](../../k8s/platform-demo/README.md)
for the opt-in cluster demo, least-privilege access and operator runbook.

This is a single-operator platform foundation, not an internet-facing multi-tenant
service. Production needs authenticated/authorized operators, tenancy, durable shared
storage, audit retention and a controlled model/registry supply chain.

## Enable local AI advice

The existing `docker/ollama/docker-compose.yml` can serve a locally provisioned model.
Start/provision it using the root README's Ollama instructions before a disconnected demo.
For the **new platform API**, set these variables in its terminal before restarting it:

```powershell
$env:RESCUE_OLLAMA_URL = "http://127.0.0.1:11434"
$env:RESCUE_OLLAMA_MODEL = "phi3:mini" # must match a model already provisioned in Ollama
```

The existing clone-recovery service's `OLLAMA_*` settings do not configure this API.
For Kubernetes, the platform requires a loopback Ollama sidecar; an arbitrary remote
model URL is deliberately rejected. Model provisioning may require connectivity and
does not by itself demonstrate an air-gapped supply chain.

The optional real-API browser test uses a separately started Java instance with an
isolated metadata file; it is not enabled during fixture-only UI checks:

```powershell
$env:RESCUE_API_URL = "http://127.0.0.1:8091"
$env:RESCUE_INTEGRATION = "1"
npm run test:browser -- api-integration.spec.js
```
