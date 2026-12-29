# Opt-in Sovereign Rescue platform demo

This packaging is **not deployed automatically**. Use only a disposable, explicitly approved
non-production AKS cluster/namespace. It does not alter the existing `k8s/base` demo.
No cluster-admin binding, ingress, LoadBalancer, NodePort, real credentials, or public UI/API
is included. The default API cannot read or mutate Kubernetes: live flags are false and its
service-account token is not mounted.

## Components and boundaries

All six Deployments and ClusterIP Services are in `sovereign-demo`:

| Component | Service port | Purpose |
| --- | --- | --- |
| `sovereign-rescue-ui` | 8080 | React/Vite build served by unprivileged nginx; `/api/` proxies to Java on 8090 |
| `sovereign-rescue-api` | 8090 | Generic workload platform; metadata persisted only for the lifetime of its pod |
| `orders-api` | 8080 | Existing Java sample, existing Dockerfile, PostgreSQL datasource and actuator probes |
| `postgres` | 5432 | Disposable sample database; password supplied out of band |
| `local-registry` | 5000 | HTTP registry inventory/reachability demo, **not an AKS image supply chain** |
| `prometheus` | 9090 | Static Orders actuator scrape; no Kubernetes discovery permissions |

The UI exposes Workloads, Dependency Map, Validation, AI Rescue, Evidence Center, and
Executive Report. Ports 8090/8080 are container overrides; local Java development may use
another port, so set `SERVER_PORT=8090` or set Vite's `RESCUE_API_URL` accordingly.

All storage is `emptyDir`: database, backups, registry inventory, metrics, and platform
metadata disappear when their pods are replaced. This avoids creating cloud disks but
**does not demonstrate durable backup/restore or production availability**. Export evidence
before rollout/cleanup. One replica is intentional; no HA/RTO guarantee is implied.

Ingress NetworkPolicy permits same-namespace pods only. Enforcement requires a supported,
enabled network-policy provider; confirm it with your platform operator. Egress is **not**
restricted by this base. The Orders sample deliberately retains external package-feed,
identity, and registry declarations. Empty probe endpoints and `assumed-present` observations
are not proof of secret-store or backup availability. The registry declaration must describe
the actual image source, not the demo HTTP inventory.

The platform API has no production authentication layer here. Treat every namespace tenant
and anyone with port-forward access as trusted. ClusterIP and NetworkPolicy are not user
authentication. Before any shared deployment, add approved authentication/TLS, audit retention,
admission controls, resource quotas, and a reviewed network policy. Never port-forward on
`0.0.0.0` or publish this unauthenticated API.

## Build your own images

Run commands from the repository root in PowerShell. Builds below fetch public base images,
npm packages, Maven dependencies, and kubectl unless you substitute approved mirrors.
They are **not air-gapped builds**. Choose scanned, pinned versions/digests and an approved
registry reachable by the AKS nodes. Do not put registry passwords into YAML or build args.

```powershell
$Registry = '<your-approved-registry-host>'
$Tag = '<unique-demo-tag>'
docker build --build-arg "IMAGE_REFERENCE=$Registry/sovereign-demo/orders-api:$Tag" -t "$Registry/sovereign-demo/orders-api:$Tag" app\orders-api
docker build -f docker\platform-demo\api.Dockerfile -t "$Registry/sovereign-demo/sovereign-rescue-api:$Tag" app\sovereign-rescue-api
docker build -t "$Registry/sovereign-demo/sovereign-rescue-ui:$Tag" app\sovereign-rescue-dashboard
docker push "$Registry/sovereign-demo/orders-api:$Tag"
docker push "$Registry/sovereign-demo/sovereign-rescue-api:$Tag"
docker push "$Registry/sovereign-demo/sovereign-rescue-ui:$Tag"
```

Configure approved managed identity/ACR pull permissions outside this example, or provision
an approved imagePullSecret out of band and reference it on the relevant service accounts.
Replace all three `registry.example.invalid` names/tags in `base/kustomization.yaml` with
your images. Also review/mirror/pin `postgres`, `registry`, `prometheus`, build and runtime
base images. Set the Orders boundary ConfigMap's registry declaration and approved registry
hosts to the actual operator-approved source; declarations alone are not verification.
The API build includes kubectl 1.34.1; override `KUBECTL_IMAGE` for the target cluster's
supported version skew (normally within one minor version), using a vetted image containing
`/bin/kubectl`. The API requires Java 21. Container builds skip tests; run the module tests
separately before publishing.

For a disposable **local kind cluster only**, `kind load docker-image <each-built-image>
--name <cluster>` can preload images. Change the local manifests' image names to match and
use `imagePullPolicy: IfNotPresent`. This tests a cached/local image path, not pull
independence. Restore `Always` before any genuine image-pull experiment. AKS does not support
`kind load`; push to a node-reachable approved registry instead.

### Why `local-registry:5000` is not the AKS registry

Pod DNS/ClusterIP reachability does not imply kubelet/container-runtime reachability.
Kubelets pull images from the node network, not from inside the application pod.
The bundled registry has no TLS/authentication, has ephemeral storage, and is restricted
to namespace ingress. Do **not** point AKS Deployment images to
`local-registry.sovereign-demo.svc.cluster.local:5000`, claim it is sovereign recovery,
or disable node TLS verification. You can port-forward its `/v2/` and catalog endpoints
for disposable inventory demonstrations only. A real in-boundary registry requires
operator-provisioned node-routable DNS/endpoints, trusted TLS, authentication/authorization,
durable storage, retention, provenance, and demonstrated uncached pulls. Configuring node
trust/networking is intentionally outside these manifests.

## Review, render, and explicitly install

Rendering is local and makes no cluster calls:

```powershell
kubectl kustomize k8s\platform-demo
kubectl kustomize k8s\platform-demo\live
# Requires Python + PyYAML already installed:
python scripts\platform-demo\validate.py
```

**The following commands change only an operator-selected demo cluster. They have not been
executed by the packaging task.** A namespace creator must provision the namespace first;
the API itself never receives namespace-creation permissions.

```powershell
$Context = '<explicit-approved-demo-kubecontext>'
kubectl --context $Context get namespace sovereign-demo
# If absent and approved:
kubectl --context $Context apply -f k8s\platform-demo\base\namespace.yaml
.\scripts\platform-demo\New-DemoSecret.ps1 -Context $Context -Apply
kubectl --context $Context apply --dry-run=server -k k8s\platform-demo
kubectl --context $Context apply -k k8s\platform-demo
'postgres', 'orders-api', 'local-registry', 'prometheus', 'sovereign-rescue-api', 'sovereign-rescue-ui' | ForEach-Object {
    kubectl --context $Context -n sovereign-demo rollout status "deployment/$_" --timeout=180s
    if ($LASTEXITCODE -ne 0) { throw "Deployment $_ did not become ready" }
}
kubectl --context $Context -n sovereign-demo port-forward --address 127.0.0.1 service/sovereign-rescue-ui 8088:8080
```

Open `http://127.0.0.1:8088`. The secret generator creates a cryptographically random password
in memory and pipes it to `kubectl create`, without writing a credential file or displaying
the password. It refuses to run without `-Apply`, and refuses to replace an existing Secret.
Do not run under shell debugging/transcription that records pipeline content. For retained
environments use your approved secret-management workflow instead; rotating the Secret alone
does not rotate an initialized PostgreSQL password.

## Enable the live adapter only after approval

Review `live/config.yaml`: cluster id/context `demo`, namespace `sovereign-demo`, target
`orders-api`, container `orders-api`, explicitly non-production. The kubeconfig stores only
the API endpoint and **references** the projected service-account token and CA; it contains
no credential data. Never mount a user's kubeconfig or admin credentials into the API.

The live overlay adds **get and patch only for the named `orders-api` Deployment**,
plus namespace list access to Services, Pods, ReplicaSets, and Events. It cannot read
other Deployments, Secret or ConfigMap objects, or pod logs, exec into pods,
write ConfigMaps, mutate other Deployments, delete pods, create workloads, read nodes, or
list arbitrary namespaces. Onboarding sees secret references in workload specs, not their
values. Literal workload environment variables remain readable; do not store secrets in
them. Kubernetes RBAC cannot redact individual fields.

RBAC also cannot restrict a Deployment patch to images/approved fields or label selectors.
Patch permission can change the whole pod template, including service account, volumes,
and secret references. Application allowlists are defense in depth, not a substitute for
admission policy. Keep unrelated secrets/workloads out of this disposable namespace, and
use a reviewed admission policy before trusting this in a shared environment. ResourceNames
limits the object, not fields; namespace list access observes all Pods, Services,
ReplicaSets and Events in this namespace.

The overlay explicitly annotates Orders with `sovereign-rescue.io/allow-disruption: "true"`.
Live runs also require 1–3 replicas, the selected container's readiness probe, a configured
non-production target, and explicit per-run approval. For Existing Cluster Objects import,
the reference is the exact Deployment name `orders-api`, not a URL or label selector.

```powershell
# After reviewing image mappings/config and receiving operator approval:
kubectl --context $Context apply --dry-run=server -k k8s\platform-demo\live
kubectl --context $Context apply -k k8s\platform-demo\live
kubectl --context $Context -n sovereign-demo rollout status deployment/sovereign-rescue-api --timeout=180s
```

If testing RBAC using `kubectl auth can-i --as=system:serviceaccount:sovereign-demo:sovereign-rescue-api`,
the checking operator needs impersonation permission; do not grant it to the API.
Expected: patch `deployment/orders-api` yes; patch `deployment/postgres` no; get secrets no.
Configure only exact reviewed source-to-approved-image mappings for registry remediation;
the shipped empty `local-images` map must not invent an approved mirror.
In `live/config.yaml`, replace the target's empty map only after approving a real image:

```yaml
local-images:
  '[<exact-original-image-reference>]': '<exact-approved-image-reference>'
```

Keep the square brackets inside the quoted key: Spring binding needs them to preserve
slashes/colons. Replace the angle-bracket placeholders with actual reviewed references.
Both images must be pullable by the nodes under the experiment's intended conditions.

To disable live access, apply the base **and delete the two live RoleBindings**:

```powershell
kubectl --context $Context apply -k k8s\platform-demo
kubectl --context $Context -n sovereign-demo delete rolebinding platform-demo-reader platform-demo-orders-patch --ignore-not-found
```

Applying a base does not prune overlay-only RBAC resources. Roles/configuration may be
removed separately after disabling. Base application replaces the API pod, losing metadata.

## Integration runbook: measured evidence, not fabricated results

1. Record cluster/context, image digests, workload UID/generation, UTC start time, target
   RTO, adapter mode, and approved disruption/rollback. Export the initial workload graph
   and evidence. Start with a user-provided workload, or onboard the live Orders Deployment;
   do not represent fixture/sample data as a Kubernetes observation.
2. Confirm all workloads are ready. Separately port-forward Orders and Prometheus to
   localhost; execute the real `POST /orders` then `GET /orders` journey using the sample's
   request contract. Confirm `up{job="orders-api"}` reflects a real scrape. Readiness or TCP
   probes alone do not prove the business journey or database recovery.
3. Start a Kubernetes event watch **before** the disruption and preserve output in a
   reviewed local artifact directory. Events may expire, coalesce, or be absent:
   `kubectl --context $Context -n sovereign-demo get events --watch --output-watch-events -o json`.
   Also capture timestamped Deployment status and pod conditions before/after. Review
   artifacts for sensitive literal environment values before distributing them.
4. Run a validation from the UI with explicit approval. Match API run IDs and timestamps
   to the Kubernetes records. Record real permission-denied, timeout, unsupported-action,
   and no-AI responses; do not replace them with success examples.
5. For a **real image-pull failure**, an operator must explicitly mutate only the disposable
   Orders image to a known nonexistent tag in the same approved registry. Preserve the
   original image first. This changes a real Deployment and is not run automatically:

   ```powershell
   $OriginalImage = kubectl --context $Context -n sovereign-demo get deployment orders-api -o jsonpath='{.spec.template.spec.containers[0].image}'
   $BadImage = '<approved-registry>/sovereign-demo/orders-api:<guaranteed-nonexistent-tag>'
   kubectl --context $Context -n sovereign-demo set image deployment/orders-api "orders-api=$BadImage"
   # Observe new pod waiting reason/events (ErrImagePull/ImagePullBackOff), not just HTTP availability.
   kubectl --context $Context -n sovereign-demo get pods -l app=orders-api -o wide
   kubectl --context $Context -n sovereign-demo get events --sort-by=.metadata.creationTimestamp
   # Mandatory rollback even if the UI/API times out:
   kubectl --context $Context -n sovereign-demo set image deployment/orders-api "orders-api=$OriginalImage"
   kubectl --context $Context -n sovereign-demo rollout status deployment/orders-api --timeout=180s
   ```

   Default rolling updates can keep an old healthy pod serving throughout; report a blocked
   replacement/pull failure, not an outage unless observed. A missing tag demonstrates pull
   failure, **not** an external registry network partition or rebuild independence.
   Pod NetworkPolicy cannot block node image pulls. Never claim otherwise.
6. The live exercise restores the **original image** after observing the experiment,
   including after an approved alternative-image retest. This is not a permanent fix.
   Verify rollback actually completed; an interrupted or failed rollback requires operator
   intervention. Permanently adopting an alternative image requires a separate reviewed
   deployment change. Rerun the user journey after restoration. Compare only computed scores
   backed by recorded evidence; missing/unknown evidence stays unknown. AI suggestions,
   HTTP reachability, cached image use, and a ready Deployment do not independently prove
   recovery, compliance, or all seven dependency categories.

   The UI offers **Download Recovery Observation Certificate** only for a fresh, completed
   live retest with `RECOVERY_OBSERVED`. This qualified artifact records an image-rollout
   observation, not `READY`, full application recovery, registry independence, data integrity,
   RPO, or a permanent remediation. Preserve its scope, timestamps, rollback outcome, and
   remaining limitations when sharing it.
7. Distinguish observation deadlines (default live 60 seconds, per-command 15 seconds),
   kubectl rollout deadlines, and the workload's declared RTO (Orders 300 seconds).
   Timeouts are inconclusive/failed observations, not proof of full-RTO failure or success.
   Kubernetes image backoff can exceed a short test window. Record start/end boundaries,
   actual elapsed recovery and business validation; the nginx proxy waits up to 180 seconds,
   and a browser disconnect does not cancel or roll back an in-flight mutation.
8. Export the evidence bundle/report before API replacement. Record remaining risks:
   ephemeral storage, untested backups, no restore drill, external build feeds, unverified
   identity/key-store behavior, network-policy enforcement, and unavailable AI.

## Optional local inference

No model/provider is configured by default: display **AI unavailable**, with deterministic
validation/evidence still usable. The API accepts **loopback Ollama URLs only**, for example
`RESCUE_OLLAMA_URL=http://127.0.0.1:11434`, with `RESCUE_OLLAMA_MODEL` set to an approved model.
For Kubernetes this requires an operator-provisioned Ollama sidecar in the API pod (not
included here); for a local Java process, Ollama must run on the same host. A separate
Kubernetes Service URL is rejected. `localhost` inside a pod is not the operator laptop.
Review model provenance/resources and evidence handling. Do not use an external cloud model
silently. Loading a model/base image from the Internet during setup is an external
supply-chain dependency; local inference alone is not air-gap proof.

## Cleanup

Export evidence first. Stop port-forward processes. Only after verifying this namespace
contains **exclusively disposable demo resources**, an authorized operator may run:

```powershell
kubectl --context $Context delete namespace sovereign-demo
```

This irreversibly deletes the generated Secret and all demo state. Never run against an
existing shared namespace or production context.
