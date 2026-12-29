// ===========================================================================
// Sovereign boundary.
//
// Everything the workload is allowed to depend on when the boundary is
// enforced. The NSG on the workload subnet is the enforcement point.
// ===========================================================================

@minLength(3)
@maxLength(11)
param namePrefix string
param location string
param denyInternetEgress bool
param kubernetesVersion string
param nodeCount int
param nodeSize string
param postgresAdminLogin string
@secure()
param postgresAdminPassword string
param tags object

var suffix = uniqueString(resourceGroup().id)
var clusterName = 'aks-${namePrefix}-sov'
var registryName = 'acr${namePrefix}sov${take(suffix, 6)}'
var keyVaultName = 'kv-${namePrefix}-${take(suffix, 8)}'
var postgresName = 'pg-${namePrefix}-sov-${take(suffix, 6)}'
var workspaceName = 'log-${namePrefix}-sov'
var identityName = 'id-${namePrefix}-orders'
var vnetName = 'vnet-${namePrefix}-sov'
var storageName = 'st${namePrefix}sov${take(suffix, 8)}'

// --- Network: the boundary itself ------------------------------------------

resource nsg 'Microsoft.Network/networkSecurityGroups@2024-05-01' = {
  name: 'nsg-${namePrefix}-sov-workload'
  location: location
  tags: tags
  properties: {
    securityRules: [
      {
        // Intra-boundary traffic is always permitted.
        name: 'AllowVnetOutbound'
        properties: {
          priority: 100
          direction: 'Outbound'
          access: 'Allow'
          protocol: '*'
          sourceAddressPrefix: 'VirtualNetwork'
          destinationAddressPrefix: 'VirtualNetwork'
          sourcePortRange: '*'
          destinationPortRange: '*'
          description: 'In-boundary east-west traffic.'
        }
      }
      {
        // Azure control-plane reachability must survive isolation, otherwise
        // the cluster itself dies and we are testing the wrong failure.
        name: 'AllowAzureControlPlaneOutbound'
        properties: {
          priority: 110
          direction: 'Outbound'
          access: 'Allow'
          protocol: 'Tcp'
          sourceAddressPrefix: 'VirtualNetwork'
          destinationAddressPrefix: 'AzureCloud'
          sourcePortRange: '*'
          destinationPortRanges: [ '443' ]
          description: 'AKS control plane, ACR, Key Vault, Monitor.'
        }
      }
      {
        // THE DISRUPTION. Flipping denyInternetEgress to true is Scenario 1.
        name: 'DenyInternetOutbound'
        properties: {
          priority: 4000
          direction: 'Outbound'
          access: denyInternetEgress ? 'Deny' : 'Allow'
          protocol: '*'
          sourceAddressPrefix: 'VirtualNetwork'
          destinationAddressPrefix: 'Internet'
          sourcePortRange: '*'
          destinationPortRange: '*'
          description: denyInternetEgress
            ? 'SOVEREIGN ISOLATION ACTIVE: public registry, public package feed and external identity are unreachable.'
            : 'Baseline: external assumptions are reachable. This is what the prototype proves is unsafe.'
        }
      }
    ]
  }
}

resource vnet 'Microsoft.Network/virtualNetworks@2024-05-01' = {
  name: vnetName
  location: location
  tags: tags
  properties: {
    addressSpace: {
      addressPrefixes: [ '10.20.0.0/16' ]
    }
    subnets: [
      {
        name: 'snet-workload'
        properties: {
          addressPrefix: '10.20.0.0/20'
          networkSecurityGroup: { id: nsg.id }
          privateEndpointNetworkPolicies: 'Disabled'
        }
      }
      {
        name: 'snet-data'
        properties: {
          addressPrefix: '10.20.16.0/24'
          delegations: [
            {
              name: 'postgres-delegation'
              properties: { serviceName: 'Microsoft.DBforPostgreSQL/flexibleServers' }
            }
          ]
        }
      }
      {
        name: 'snet-privatelink'
        properties: {
          addressPrefix: '10.20.17.0/24'
          privateEndpointNetworkPolicies: 'Disabled'
        }
      }
    ]
  }
}

resource workloadSubnet 'Microsoft.Network/virtualNetworks/subnets@2024-05-01' existing = {
  parent: vnet
  name: 'snet-workload'
}

resource dataSubnet 'Microsoft.Network/virtualNetworks/subnets@2024-05-01' existing = {
  parent: vnet
  name: 'snet-data'
}

// --- Local telemetry: the in-boundary observability path -------------------

resource workspace 'Microsoft.OperationalInsights/workspaces@2023-09-01' = {
  name: workspaceName
  location: location
  tags: tags
  properties: {
    sku: { name: 'PerGB2018' }
    retentionInDays: 30
    features: { enableLogAccessUsingOnlyResourcePermissions: true }
  }
}

// --- Local artifact store: the approved registry ---------------------------

resource registry 'Microsoft.ContainerRegistry/registries@2023-07-01' = {
  name: registryName
  location: location
  tags: tags
  sku: { name: 'Premium' }
  properties: {
    adminUserEnabled: false
    // Premium + private endpoint means an isolated cluster can still pull.
    publicNetworkAccess: denyInternetEgress ? 'Disabled' : 'Enabled'
    networkRuleBypassOptions: 'AzureServices'
    zoneRedundancy: 'Disabled'
  }
}

resource acrPrivateDns 'Microsoft.Network/privateDnsZones@2024-06-01' = {
  name: 'privatelink.azurecr.io'
  location: 'global'
  tags: tags
}

resource acrDnsLink 'Microsoft.Network/privateDnsZones/virtualNetworkLinks@2024-06-01' = {
  parent: acrPrivateDns
  name: 'link-${vnetName}'
  location: 'global'
  properties: {
    registrationEnabled: false
    virtualNetwork: { id: vnet.id }
  }
}

resource acrPrivateEndpoint 'Microsoft.Network/privateEndpoints@2024-05-01' = {
  name: 'pe-${registryName}'
  location: location
  tags: tags
  properties: {
    subnet: { id: '${vnet.id}/subnets/snet-privatelink' }
    privateLinkServiceConnections: [
      {
        name: 'acr-connection'
        properties: {
          privateLinkServiceId: registry.id
          groupIds: [ 'registry' ]
        }
      }
    ]
  }
}

resource acrPrivateDnsGroup 'Microsoft.Network/privateEndpoints/privateDnsZoneGroups@2024-05-01' = {
  parent: acrPrivateEndpoint
  name: 'default'
  properties: {
    privateDnsZoneConfigs: [
      {
        name: 'acr'
        properties: { privateDnsZoneId: acrPrivateDns.id }
      }
    ]
  }
}

// --- Local secret store ----------------------------------------------------

resource keyVault 'Microsoft.KeyVault/vaults@2023-07-01' = {
  name: keyVaultName
  location: location
  tags: tags
  properties: {
    sku: { family: 'A', name: 'standard' }
    tenantId: subscription().tenantId
    enableRbacAuthorization: true
    enableSoftDelete: true
    softDeleteRetentionInDays: 7
    publicNetworkAccess: denyInternetEgress ? 'Disabled' : 'Enabled'
    networkAcls: {
      bypass: 'AzureServices'
      defaultAction: denyInternetEgress ? 'Deny' : 'Allow'
      virtualNetworkRules: [
        { id: workloadSubnet.id, ignoreMissingVnetServiceEndpoint: true }
      ]
    }
  }
}

resource dbPasswordSecret 'Microsoft.KeyVault/vaults/secrets@2023-07-01' = {
  parent: keyVault
  name: 'orders-db-password'
  properties: {
    value: postgresAdminPassword
    contentType: 'text/plain'
  }
}

// --- Local data store ------------------------------------------------------

resource postgresPrivateDns 'Microsoft.Network/privateDnsZones@2024-06-01' = {
  name: '${postgresName}.private.postgres.database.azure.com'
  location: 'global'
  tags: tags
}

resource postgresDnsLink 'Microsoft.Network/privateDnsZones/virtualNetworkLinks@2024-06-01' = {
  parent: postgresPrivateDns
  name: 'link-${vnetName}'
  location: 'global'
  properties: {
    registrationEnabled: false
    virtualNetwork: { id: vnet.id }
  }
}

resource postgres 'Microsoft.DBforPostgreSQL/flexibleServers@2024-08-01' = {
  name: postgresName
  location: location
  tags: tags
  sku: {
    name: 'Standard_B1ms'
    tier: 'Burstable'
  }
  properties: {
    version: '16'
    administratorLogin: postgresAdminLogin
    administratorLoginPassword: postgresAdminPassword
    storage: { storageSizeGB: 32 }
    backup: {
      backupRetentionDays: 7
      // Geo-redundant backup would move data out of the boundary. Keeping it
      // disabled is a sovereign requirement the policy pack asserts.
      geoRedundantBackup: 'Disabled'
    }
    highAvailability: { mode: 'Disabled' }
    network: {
      delegatedSubnetResourceId: dataSubnet.id
      privateDnsZoneArmResourceId: postgresPrivateDns.id
    }
  }
  dependsOn: [ postgresDnsLink ]
}

resource ordersDatabase 'Microsoft.DBforPostgreSQL/flexibleServers/databases@2024-08-01' = {
  parent: postgres
  name: 'orders'
  properties: {
    charset: 'UTF8'
    collation: 'en_US.utf8'
  }
}

// --- Local backup destination ----------------------------------------------

resource backupStorage 'Microsoft.Storage/storageAccounts@2023-05-01' = {
  name: storageName
  location: location
  tags: union(tags, { role: 'local-backup' })
  sku: { name: 'Standard_LRS' }
  kind: 'StorageV2'
  properties: {
    minimumTlsVersion: 'TLS1_2'
    allowBlobPublicAccess: false
    supportsHttpsTrafficOnly: true
    publicNetworkAccess: denyInternetEgress ? 'Disabled' : 'Enabled'
  }
}

resource backupContainer 'Microsoft.Storage/storageAccounts/blobServices/containers@2023-05-01' = {
  name: '${storageName}/default/orders-backup'
  properties: { publicAccess: 'None' }
  dependsOn: [ backupStorage ]
}

// --- Workload identity: the approved local operator identity ---------------

resource workloadIdentity 'Microsoft.ManagedIdentity/userAssignedIdentities@2023-01-31' = {
  name: identityName
  location: location
  tags: tags
}

// --- The cluster -----------------------------------------------------------

resource cluster 'Microsoft.ContainerService/managedClusters@2024-05-01' = {
  name: clusterName
  location: location
  tags: tags
  identity: { type: 'SystemAssigned' }
  properties: {
    dnsPrefix: '${clusterName}-dns'
    kubernetesVersion: kubernetesVersion
    enableRBAC: true
    disableLocalAccounts: false
    oidcIssuerProfile: { enabled: true }
    securityProfile: {
      workloadIdentity: { enabled: true }
    }
    agentPoolProfiles: [
      {
        name: 'system'
        mode: 'System'
        count: nodeCount
        vmSize: nodeSize
        osType: 'Linux'
        osSKU: 'Ubuntu'
        type: 'VirtualMachineScaleSets'
        vnetSubnetID: workloadSubnet.id
        maxPods: 50
      }
    ]
    networkProfile: {
      networkPlugin: 'azure'
      // Calico is required so Kubernetes NetworkPolicy objects are enforced.
      // Scenario 1 and 3 depend on this.
      networkPolicy: 'calico'
      loadBalancerSku: 'standard'
      outboundType: 'loadBalancer'
      serviceCidr: '10.30.0.0/16'
      dnsServiceIP: '10.30.0.10'
    }
    addonProfiles: {
      omsagent: {
        enabled: true
        config: { logAnalyticsWorkspaceResourceID: workspace.id }
      }
      azureKeyvaultSecretsProvider: {
        enabled: true
        config: { enableSecretRotation: 'true' }
      }
    }
  }
}

// --- Role assignments: the cluster may pull only from the local registry ---

var acrPullRoleId = '7f951dda-4ed3-4680-a7ca-43fe172d538d'
var keyVaultSecretsUserRoleId = '4633458b-17de-408a-b874-0445c86b69e6'
var storageBlobContributorRoleId = 'ba92f5b4-2d11-453d-a403-e96b0029c9fe'

resource acrPull 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(registry.id, cluster.id, acrPullRoleId)
  scope: registry
  properties: {
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', acrPullRoleId)
    principalId: cluster.properties.identityProfile.kubeletidentity.objectId
    principalType: 'ServicePrincipal'
  }
}

resource kvSecretsUser 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(keyVault.id, workloadIdentity.id, keyVaultSecretsUserRoleId)
  scope: keyVault
  properties: {
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', keyVaultSecretsUserRoleId)
    principalId: workloadIdentity.properties.principalId
    principalType: 'ServicePrincipal'
  }
}

resource backupWriter 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(backupStorage.id, workloadIdentity.id, storageBlobContributorRoleId)
  scope: backupStorage
  properties: {
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', storageBlobContributorRoleId)
    principalId: workloadIdentity.properties.principalId
    principalType: 'ServicePrincipal'
  }
}

// --- Federated credential: binds the k8s service account to the identity ---

resource federatedCredential 'Microsoft.ManagedIdentity/userAssignedIdentities/federatedIdentityCredentials@2023-01-31' = {
  parent: workloadIdentity
  name: 'orders-api-sovereign-operator'
  properties: {
    issuer: cluster.properties.oidcIssuerProfile.issuerURL
    subject: 'system:serviceaccount:sovereign:orders-api'
    audiences: [ 'api://AzureADTokenExchange' ]
  }
}

output clusterName string = cluster.name
output registryLoginServer string = registry.properties.loginServer
output registryName string = registry.name
output keyVaultUri string = keyVault.properties.vaultUri
output keyVaultName string = keyVault.name
output postgresFqdn string = postgres.properties.fullyQualifiedDomainName
output postgresDatabase string = ordersDatabase.name
output logAnalyticsId string = workspace.id
output workloadIdentityClientId string = workloadIdentity.properties.clientId
output oidcIssuerUrl string = cluster.properties.oidcIssuerProfile.issuerURL
output backupStorageAccount string = backupStorage.name
output vnetId string = vnet.id
