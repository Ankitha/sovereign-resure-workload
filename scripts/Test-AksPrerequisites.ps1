<#
.SYNOPSIS
Performs read-only client, Azure identity, and approved AKS resource checks.
#>
[CmdletBinding()]
param(
    [string]$SubscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a',
    [string]$TenantId = 'f6b400d5-f556-4354-8edd-a59113ba5df3',
    [string]$ResourceGroup = 'rg-sovereign-rescue',
    [string]$OriginalCluster = 'aks-sr-original',
    [string]$RecoveryCluster = 'aks-sr-recovery',
    [string]$AcrName = 'acrsrprilnu01'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Invoke-Checked {
    param([Parameter(Mandatory)][string]$File, [string[]]$Arguments = @())
    $output = & $File @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$File failed with exit code $LASTEXITCODE."
    }
    return $output
}

function Assert-Guid {
    param([string]$Name, [string]$Value)
    $parsed = [Guid]::Empty
    if (-not [Guid]::TryParse($Value, [ref]$parsed)) {
        throw "$Name must be the complete GUID; the approved value was supplied only as an abbreviation."
    }
}

Assert-Guid 'SubscriptionId' $SubscriptionId
Assert-Guid 'TenantId' $TenantId
foreach ($command in @('az', 'kubectl', 'kubelogin', 'java', 'mvn', 'docker')) {
    if (-not (Get-Command $command -ErrorAction SilentlyContinue)) {
        throw "Required command '$command' was not found on PATH."
    }
}

$account = Invoke-Checked az @('account', 'show', '--subscription', $SubscriptionId, '--output', 'json') |
    ConvertFrom-Json
if ($account.id -ne $SubscriptionId -or $account.tenantId -ne $TenantId) {
    throw "Azure account does not match the approved subscription and tenant."
}

$acr = Invoke-Checked az @(
    'acr', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
    '--name', $AcrName, '--output', 'json'
) | ConvertFrom-Json

$clusters = foreach ($clusterName in @($OriginalCluster, $RecoveryCluster)) {
    $cluster = Invoke-Checked az @(
        'aks', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
        '--name', $clusterName, '--output', 'json'
    ) | ConvertFrom-Json
    if (-not $cluster.identityProfile.kubeletidentity.objectId) {
        throw "AKS cluster '$clusterName' has no kubelet managed identity object ID."
    }
    if ($cluster.networkProfile.networkPolicy -cnotin @('azure', 'calico', 'cilium')) {
        throw "AKS cluster '$clusterName' does not enforce a supported NetworkPolicy provider."
    }
    [ordered]@{
        name = $cluster.name
        resourceId = $cluster.id
        provisioningState = $cluster.provisioningState
        powerState = $cluster.powerState.code
        networkPolicy = $cluster.networkProfile.networkPolicy
        kubeletIdentityObjectId = $cluster.identityProfile.kubeletidentity.objectId
    }
}

[ordered]@{
    verifiedAtUtc = [DateTime]::UtcNow.ToString('o')
    identity = [ordered]@{
        subscriptionId = $account.id
        tenantId = $account.tenantId
        signedInAs = $account.user.name
    }
    resourceGroup = $ResourceGroup
    acr = [ordered]@{ name = $acr.name; resourceId = $acr.id; loginServer = $acr.loginServer }
    clusters = @($clusters)
    note = 'Read-only verification only; no Azure or Kubernetes resource was changed.'
} | ConvertTo-Json -Depth 6
