Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path (Split-Path -Parent $PSScriptRoot) 'AcrTagSafety.ps1')

$subscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a'
$acrName = 'acrsrprilnu01'
$repository = 'orders-api'
$tag = 'git-36b1c03da964a1caed4fb00a99a6c7be35440b4b'

$firstPushCalls = [System.Collections.Generic.List[object]]::new()
$firstPushInvoker = {
    param([string[]]$Arguments)
    $firstPushCalls.Add($Arguments)
    return @('another-repository')
}
Assert-AcrTagAvailable -SubscriptionId $subscriptionId -AcrName $acrName `
    -ImageRepository $repository -ImageTag $tag -AzureCliJsonInvoker $firstPushInvoker
if ($firstPushCalls.Count -ne 1 -or $firstPushCalls[0][2] -ne 'list') {
    throw 'First-push check must stop after a successful repository list.'
}

$existingTagCalls = [System.Collections.Generic.List[object]]::new()
$existingTagInvoker = {
    param([string[]]$Arguments)
    $existingTagCalls.Add($Arguments)
    if ($Arguments[2] -eq 'list') {
        return @($repository)
    }
    return @('older-tag', $tag)
}
$existingTagRejected = $false
try {
    Assert-AcrTagAvailable -SubscriptionId $subscriptionId -AcrName $acrName `
        -ImageRepository $repository -ImageTag $tag -AzureCliJsonInvoker $existingTagInvoker
}
catch {
    if ($_.Exception.Message -ne "Refusing to overwrite existing ACR tag '$tag'.") {
        throw
    }
    $existingTagRejected = $true
}
if (-not $existingTagRejected -or $existingTagCalls.Count -ne 2) {
    throw 'An existing immutable tag must be rejected after querying its repository.'
}

$queryFailureInvoker = {
    param([string[]]$Arguments)
    throw 'simulated authentication failure'
}
$queryFailureRejected = $false
try {
    Assert-AcrTagAvailable -SubscriptionId $subscriptionId -AcrName $acrName `
        -ImageRepository $repository -ImageTag $tag -AzureCliJsonInvoker $queryFailureInvoker
}
catch {
    if ($_.Exception.Message -ne 'simulated authentication failure') {
        throw
    }
    $queryFailureRejected = $true
}
if (-not $queryFailureRejected) {
    throw 'Repository query failures must remain fatal.'
}

Write-Output 'Prepare-AksImage ACR safety contracts passed.'
