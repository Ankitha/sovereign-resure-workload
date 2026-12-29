# AKS deployment assets

The `original` and `recovery` overlays deploy the same immutable ACR image into
independent `sr-original` and `sr-recovery` namespaces. Replace
`<immutable-tag>` only through `Deploy-AksWorkloads.ps1`; never use `latest`.
Database credentials are intentionally absent and are generated independently
at deployment time.

Both namespaces are default-deny and permit only CoreDNS plus labelled
same-namespace orders traffic. This is pod isolation under Azure Network
Policy, not an air gap: AKS control-plane, node, and kubelet/ACR image-pull
traffic are outside Kubernetes `NetworkPolicy` scope.

The original overlay has no recovery/chaos Role or RoleBinding. Recovery RBAC
is a namespace `Role`: Deployment and NetworkPolicy access is name-constrained;
dynamic Pod deletion is namespace-scoped because Kubernetes RBAC cannot apply
label constraints. The adapter enforces the Pod label/binding restriction. The
E2E runner uses a short-lived recovery ServiceAccount token rather than the
operator's broad Azure kubeconfig. No public `Service`, `LoadBalancer`, or
`Ingress` is created.

## Architecture and data flow

```mermaid
flowchart LR
  A[ACR immutable tag] --> O[aks-sr-original / sr-original]
  A --> R[aks-sr-recovery / sr-recovery]
  S[PowerShell safety preflight] --> O
  S --> R
  E[Java typed adapter] -->|short-lived namespace RBAC| R
  E -. hard deny .-> O
  O --> OH[before/during/after health reads]
  R --> RR[impact check -> rollback -> recovery check]
```

The overlays contain no application data or Secret values. Deployment generates
independent credentials and posts separate deterministic seed records to each
environment. The clone has no runtime call or storage dependency on original.

## Verified prerequisites

- Azure CLI authenticated to subscription
  `04ca2a8f-1dc9-41de-8903-57451cbefe1a` in tenant
  `f6b400d5-f556-4354-8edd-a59113ba5df3`.
- Owner/Contributor permission sufficient for ACR push/role reads and Azure
  Kubernetes Service RBAC Cluster Admin on both clusters.
- `aks-sr-original` and `aks-sr-recovery` in `rg-sovereign-rescue`;
  both must report an enforcing `azure`, `calico`, or `cilium` NetworkPolicy.
- Both kubelet identities require `AcrPull` on `acrsrprilnu01`.
- PowerShell 7, Azure CLI, `kubectl`, Docker, JDK 21, and Maven 3.9+.
- Real application secrets should use AKS workload identity and Key Vault CSI.
  This H2 demo generates independent ephemeral Kubernetes Secret values only.

Operator workflow:

1. `Test-AksPrerequisites.ps1` (read-only Azure and client checks).
2. `Prepare-AksImage.ps1` (local build; pushing requires its explicit switch).
3. `Deploy-AksWorkloads.ps1 -ImageTag <immutable-tag> -Approval DEPLOY-AKS-WORKLOADS`.
4. `Invoke-AksE2E.ps1 -Approval RUN-RECOVERY-SCENARIO`.
5. If required, run `Remove-AksWorkloads.ps1` with its exact confirmation.

`kubelogin` is a required client prerequisite. Deployment converts each
cluster-specific kubeconfig to `azurecli` login mode after retrieval, so the
existing Azure CLI session supplies user authentication without device-code
prompts. The workflow does not request admin credentials or use local accounts.
Scripted readiness polling uses the same 10-second request budget as the
rendered readiness probe and a bounded retry window below rollout's 300 seconds.

Scripts default to the approved subscription, tenant, and resource names.
Mutation scripts reject overrides of those identities. Building locally is safe;
ACR push, deployment, live execution, and cleanup each use a different explicit
approval string.

## Live support matrix

| Scenario | Live behavior | Verification |
|---|---|---|
| Deployment scale to zero | Supported demonstration default | replicas reach zero, then original count and health recover |
| Named dependency isolation | Supported | named allow policy removed and restored |
| DNS/egress block | Supported | named DNS allow policy removed and restored |
| Pod replacement | Supported with a freshly generated exact Pod/controller binding | old UID deleted and a ready same-controller replacement appears |
| Latency and remaining logical catalog | Unsupported live | reported as `UNSUPPORTED`; logical simulation remains available |

NetworkPolicy scenarios verify Kubernetes object state and require an enforcing
AKS provider. They do not claim physical isolation or latency injection.

## Cleanup

Cleanup is deliberately separate and namespace-only:

```powershell
.\scripts\Remove-AksWorkloads.ps1 `
  -Confirmation DELETE-sr-original-AND-sr-recovery
```

The script re-verifies each kubeconfig against its exact ARM cluster FQDN before
deleting `sr-original` or `sr-recovery`. It never deletes the AKS clusters, ACR,
resource group, node resource groups, or subscription resources.

## Troubleshooting

| Symptom | Check |
|---|---|
| `AcrPull` preflight failure | Verify each AKS kubelet object ID has `AcrPull` at the ACR scope |
| Image pull failure | Confirm the write-once tag exists in `acrsrprilnu01` and the rendered image has no placeholder |
| API identity rejection | Regenerate separate kubeconfigs with `Deploy-AksWorkloads.ps1`; never swap them |
| Namespace identity rejection | Reapply the correct overlay and inspect its `sovereignrescue.io/*` labels |
| Network scenario unsupported | Confirm AKS `networkProfile.networkPolicy` is `azure`, `calico`, or `cilium` |
| Live action forbidden | Confirm recovery Role/RoleBinding exists and the E2E runner can mint its short-lived token |
| Recovery failure | Inspect the secret-free `.aks-results` summary, then verify replicas and all four baseline NetworkPolicies |

Existing cost is dominated by the two AKS nodes, load balancer/public IP
infrastructure, disks, and Basic ACR storage. These overlays add no public
service, database, Key Vault, monitoring workspace, cluster, or resource group.
