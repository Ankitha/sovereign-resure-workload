// ===========================================================================
// Sovereign Rescue — reference workload infrastructure
//
// Deploys TWO boundaries so a disruption is a real network fact, not a label:
//
//   sovereign boundary : AKS + private ACR + private Postgres + Key Vault +
//                        local Log Analytics, on a VNet whose NSG can be
//                        flipped to deny all internet egress.
//   external boundary  : AKS + a Log Analytics workspace that stands in for
//                        "telemetry outside the boundary", plus the public
//                        registry and public package feed which are simply
//                        the internet.
//
// The `denyInternetEgress` parameter is a first-class disruption affordance:
// redeploying with it set to true is Scenario 1 executed through IaC.
//
//   az deployment sub create \
//     --location westeurope \
//     --template-file main.bicep \
//     --parameters @main.parameters.json
// ===========================================================================

targetScope = 'subscription'

@description('Prefix for all resource names. Lowercase alphanumeric, 3-11 chars.')
@minLength(3)
@maxLength(11)
param namePrefix string = 'sovrescue'

@description('Region hosting the sovereign boundary.')
param sovereignLocation string = 'westeurope'

@description('Region hosting the external boundary. Must differ from the sovereign region to make the boundary meaningful.')
param externalLocation string = 'eastus'

@description('DISRUPTION SWITCH. When true the sovereign subnet NSG denies all outbound internet traffic, which is Scenario 1 (external isolation) applied at the infrastructure layer.')
param denyInternetEgress bool = false

@description('Kubernetes version for both clusters.')
param kubernetesVersion string = '1.30'

@description('Node count per cluster.')
@minValue(1)
@maxValue(10)
param nodeCount int = 2

@description('VM size for cluster nodes.')
param nodeSize string = 'Standard_D2s_v5'

@description('Administrator login for the sovereign PostgreSQL server.')
param postgresAdminLogin string = 'sovadmin'

@description('Administrator password for the sovereign PostgreSQL server.')
@secure()
param postgresAdminPassword string

@description('Deploy the external boundary. Set false to save cost once the disruption story is recorded.')
param deployExternalBoundary bool = true

@description('Tags applied to every resource.')
param tags object = {
  workload: 'orders-api'
  project: 'sovereign-rescue'
  purpose: 'hackathon-prototype'
}

var sovereignRgName = 'rg-${namePrefix}-sovereign'
var externalRgName = 'rg-${namePrefix}-external'

resource sovereignRg 'Microsoft.Resources/resourceGroups@2024-03-01' = {
  name: sovereignRgName
  location: sovereignLocation
  tags: union(tags, { boundary: 'sovereign' })
}

resource externalRg 'Microsoft.Resources/resourceGroups@2024-03-01' = if (deployExternalBoundary) {
  name: externalRgName
  location: externalLocation
  tags: union(tags, { boundary: 'external' })
}

module sovereignBoundary 'modules/sovereign-boundary.bicep' = {
  name: 'sovereign-boundary'
  scope: sovereignRg
  params: {
    namePrefix: namePrefix
    location: sovereignLocation
    denyInternetEgress: denyInternetEgress
    kubernetesVersion: kubernetesVersion
    nodeCount: nodeCount
    nodeSize: nodeSize
    postgresAdminLogin: postgresAdminLogin
    postgresAdminPassword: postgresAdminPassword
    tags: union(tags, { boundary: 'sovereign' })
  }
}

module externalBoundary 'modules/external-boundary.bicep' = if (deployExternalBoundary) {
  name: 'external-boundary'
  scope: externalRg
  params: {
    namePrefix: namePrefix
    location: externalLocation
    kubernetesVersion: kubernetesVersion
    nodeSize: nodeSize
    tags: union(tags, { boundary: 'external' })
  }
}

// --- Outputs consumed by the dependency graph builder ----------------------

output sovereignResourceGroup string = sovereignRg.name
output sovereignClusterName string = sovereignBoundary.outputs.clusterName
output sovereignRegistryLoginServer string = sovereignBoundary.outputs.registryLoginServer
output sovereignKeyVaultUri string = sovereignBoundary.outputs.keyVaultUri
output sovereignPostgresFqdn string = sovereignBoundary.outputs.postgresFqdn
output sovereignLogAnalyticsId string = sovereignBoundary.outputs.logAnalyticsId
output sovereignWorkloadIdentityClientId string = sovereignBoundary.outputs.workloadIdentityClientId
output sovereignOidcIssuerUrl string = sovereignBoundary.outputs.oidcIssuerUrl
output internetEgressDenied bool = denyInternetEgress

output externalResourceGroup string = deployExternalBoundary ? externalRgName : ''
output externalClusterName string = externalBoundary.?outputs.clusterName ?? ''
output externalLogAnalyticsId string = externalBoundary.?outputs.logAnalyticsId ?? ''
