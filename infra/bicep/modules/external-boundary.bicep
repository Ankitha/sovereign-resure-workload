// ===========================================================================
// External boundary.
//
// Deliberately minimal. Its job is to be a real, reachable place OUTSIDE the
// sovereign boundary so that "external operator" and "external monitoring"
// are genuine network destinations rather than mocks.
//
// The public container registry and public package feed are not deployed here
// because they already exist: they are the internet. Isolation from them is
// enforced by the sovereign NSG and by Kubernetes NetworkPolicy.
// ===========================================================================

@minLength(3)
@maxLength(11)
param namePrefix string
param location string
param kubernetesVersion string
param nodeSize string
param tags object

var suffix = uniqueString(resourceGroup().id)
var clusterName = 'aks-${namePrefix}-ext'
var workspaceName = 'log-${namePrefix}-ext'

// The external telemetry sink. Scenario 3 blocks egress to this workspace and
// asks whether an in-boundary operator can still observe the recovery.
resource workspace 'Microsoft.OperationalInsights/workspaces@2023-09-01' = {
  name: workspaceName
  location: location
  tags: union(tags, { role: 'external-telemetry-sink' })
  properties: {
    sku: { name: 'PerGB2018' }
    retentionInDays: 30
  }
}

// The external operator's cluster. Its identity is what Scenario 2 removes.
resource cluster 'Microsoft.ContainerService/managedClusters@2024-05-01' = {
  name: clusterName
  location: location
  tags: union(tags, { role: 'external-operator-plane' })
  identity: { type: 'SystemAssigned' }
  properties: {
    dnsPrefix: '${clusterName}-dns'
    kubernetesVersion: kubernetesVersion
    enableRBAC: true
    agentPoolProfiles: [
      {
        name: 'system'
        mode: 'System'
        count: 1
        vmSize: nodeSize
        osType: 'Linux'
        osSKU: 'Ubuntu'
        type: 'VirtualMachineScaleSets'
        maxPods: 50
      }
    ]
    networkProfile: {
      networkPlugin: 'azure'
      networkPolicy: 'calico'
      loadBalancerSku: 'standard'
      outboundType: 'loadBalancer'
      serviceCidr: '10.40.0.0/16'
      dnsServiceIP: '10.40.0.10'
    }
    addonProfiles: {
      omsagent: {
        enabled: true
        config: { logAnalyticsWorkspaceResourceID: workspace.id }
      }
    }
  }
}

// Identity representing the remote operator. Scenario 2 proves the sovereign
// cluster must not require this principal in order to recover.
resource externalOperatorIdentity 'Microsoft.ManagedIdentity/userAssignedIdentities@2023-01-31' = {
  name: 'id-${namePrefix}-external-operator-${take(suffix, 5)}'
  location: location
  tags: union(tags, { role: 'external-operator' })
}

output clusterName string = cluster.name
output logAnalyticsId string = workspace.id
output logAnalyticsCustomerId string = workspace.properties.customerId
output externalOperatorPrincipalId string = externalOperatorIdentity.properties.principalId
output externalOperatorClientId string = externalOperatorIdentity.properties.clientId
