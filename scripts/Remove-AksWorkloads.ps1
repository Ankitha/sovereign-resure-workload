<#
.SYNOPSIS
Deletes only the approved workload namespaces, after an exact confirmation.
#>
[CmdletBinding()]
param(
    [string]$SubscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a',
    [string]$ResourceGroup = 'rg-sovereign-rescue',
    [string]$OriginalCluster = 'aks-sr-original',
    [string]$RecoveryCluster = 'aks-sr-recovery',
    [string]$OriginalKubeconfig = '',
    [string]$RecoveryKubeconfig = '',
    [string[]]$Namespaces = @('sr-original', 'sr-recovery'),
    [string]$Confirmation = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Invoke-Checked {
    param([Parameter(Mandatory)][string]$File, [string[]]$Arguments = @())
    $output = & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File failed with exit code $LASTEXITCODE." }
    return $output
}

function Assert-KubeconfigMatchesCluster {
    param([string]$Kubeconfig, [string]$ClusterName)
    $cluster = Invoke-Checked az @(
        'aks', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
        '--name', $ClusterName, '--output', 'json'
    ) | ConvertFrom-Json
    $server = (Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'config', 'view', '--minify',
        '-o', 'jsonpath={.clusters[0].cluster.server}'
    )).Trim()
    $serverHost = ([Uri]$server).DnsSafeHost
    $expectedHosts = @($cluster.fqdn, $cluster.privateFqdn) |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    if ($expectedHosts -notcontains $serverHost) {
        throw "Kubeconfig does not match approved cluster '$ClusterName'."
    }
}

$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $OriginalKubeconfig) { $OriginalKubeconfig = Join-Path $repoRoot '.aks-runtime\original.kubeconfig' }
if (-not $RecoveryKubeconfig) { $RecoveryKubeconfig = Join-Path $repoRoot '.aks-runtime\recovery.kubeconfig' }
if ($Confirmation -cne 'DELETE-sr-original-AND-sr-recovery') {
    throw 'Cleanup requires -Confirmation DELETE-sr-original-AND-sr-recovery.'
}
if ($SubscriptionId -cne '04ca2a8f-1dc9-41de-8903-57451cbefe1a' -or
    $ResourceGroup -cne 'rg-sovereign-rescue' -or
    $OriginalCluster -cne 'aks-sr-original' -or
    $RecoveryCluster -cne 'aks-sr-recovery') {
    throw 'Cleanup targets must exactly match the approved Sovereign Rescue Azure resources.'
}

$approved = @('sr-original', 'sr-recovery')
foreach ($namespace in $Namespaces) {
    if ($namespace -cnotin $approved) {
        throw "Namespace '$namespace' is not an approved workload namespace."
    }
}

$targets = @{
    'sr-original' = @{ Kubeconfig = $OriginalKubeconfig; Cluster = $OriginalCluster }
    'sr-recovery' = @{ Kubeconfig = $RecoveryKubeconfig; Cluster = $RecoveryCluster }
}
foreach ($namespace in ($Namespaces | Select-Object -Unique)) {
    $target = $targets[$namespace]
    $kubeconfig = $target.Kubeconfig
    if (-not (Test-Path -LiteralPath $kubeconfig -PathType Leaf)) {
        throw "Kubeconfig not found: $kubeconfig"
    }
    Assert-KubeconfigMatchesCluster -Kubeconfig $kubeconfig -ClusterName $target.Cluster
    & kubectl --kubeconfig $kubeconfig get "namespace/$namespace" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Could not verify namespace '$namespace'." }
    & kubectl --kubeconfig $kubeconfig delete "namespace/$namespace" --wait=true --timeout=300s
    if ($LASTEXITCODE -ne 0) { throw "Failed to delete namespace '$namespace'." }
}

[ordered]@{
    completedAtUtc = [DateTime]::UtcNow.ToString('o')
    deletedNamespaces = @($Namespaces | Select-Object -Unique)
    deletedClusters = $false
    deletedResourceGroups = $false
    deletedAzureResources = $false
} | ConvertTo-Json
