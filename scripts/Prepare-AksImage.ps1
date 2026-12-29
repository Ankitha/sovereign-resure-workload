<#
.SYNOPSIS
Builds and tests orders-api locally and optionally pushes one immutable ACR tag.
#>
[CmdletBinding()]
param(
    [string]$SubscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a',
    [string]$TenantId = 'f6b400d5-f556-4354-8edd-a59113ba5df3',
    [string]$ResourceGroup = 'rg-sovereign-rescue',
    [string]$AcrName = 'acrsrprilnu01',
    [string]$ImageRepository = 'orders-api',
    [string]$ImageTag,
    [switch]$Push,
    [string]$PushApproval = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'AcrTagSafety.ps1')

function Invoke-Checked {
    param([Parameter(Mandatory)][string]$File, [string[]]$Arguments = @())
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$File failed with exit code $LASTEXITCODE."
    }
}

function Assert-ImmutableTag {
    param([string]$Tag)
    if ([string]::IsNullOrWhiteSpace($Tag) -or
        $Tag -notmatch '^(git-[0-9a-f]{40}|sha256-[0-9a-f]{64})$') {
        throw 'ImageTag must be git-<40-hex-commit> or sha256-<64-hex-digest>.'
    }
}

$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $ImageTag) {
    $sha = (& git -C $repoRoot rev-parse HEAD).Trim()
    if ($LASTEXITCODE -ne 0 -or $sha -notmatch '^[0-9a-f]{40}$') {
        throw 'Could not derive an immutable tag from the repository commit.'
    }
    $ImageTag = "git-$sha"
}
Assert-ImmutableTag $ImageTag

$image = "$AcrName.azurecr.io/$ImageRepository`:$ImageTag"
Invoke-Checked mvn @('-B', '-f', (Join-Path $repoRoot 'app\orders-api\pom.xml'), 'clean', 'verify')
Invoke-Checked docker @(
    'build', '--file', (Join-Path $repoRoot 'app\orders-api\Dockerfile'),
    '--build-arg', "IMAGE_REFERENCE=$image", '--tag', $image,
    (Join-Path $repoRoot 'app\orders-api')
)

if ($Push) {
    if ($SubscriptionId -cne '04ca2a8f-1dc9-41de-8903-57451cbefe1a' -or
        $TenantId -cne 'f6b400d5-f556-4354-8edd-a59113ba5df3' -or
        $ResourceGroup -cne 'rg-sovereign-rescue' -or
        $AcrName -cne 'acrsrprilnu01') {
        throw 'Push target must exactly match the approved Sovereign Rescue subscription, tenant, resource group, and ACR.'
    }
    if ($PushApproval -cne 'PUSH-IMMUTABLE-IMAGE') {
        throw 'Pushing requires -PushApproval PUSH-IMMUTABLE-IMAGE.'
    }
    $dirty = @(& git -C $repoRoot status --porcelain)
    if ($LASTEXITCODE -ne 0 -or $dirty.Count -gt 0) {
        throw 'Refusing to push an image from a dirty working tree.'
    }
    $parsedSubscription = [Guid]::Empty
    $parsedTenant = [Guid]::Empty
    if (-not [Guid]::TryParse($SubscriptionId, [ref]$parsedSubscription) -or
        -not [Guid]::TryParse($TenantId, [ref]$parsedTenant)) {
        throw 'Complete subscription and tenant GUIDs are required for a push.'
    }
    $accountJson = & az account show --subscription $SubscriptionId --output json
    if ($LASTEXITCODE -ne 0) { throw 'Unable to verify the Azure account.' }
    $account = $accountJson | ConvertFrom-Json
    if ($account.id -ne $SubscriptionId -or $account.tenantId -ne $TenantId) {
        throw 'Azure account does not match the approved subscription and tenant.'
    }
    Assert-AcrTagAvailable -SubscriptionId $SubscriptionId -AcrName $AcrName `
        -ImageRepository $ImageRepository -ImageTag $ImageTag
    Invoke-Checked az @(
        'acr', 'login', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
        '--name', $AcrName
    )
    Invoke-Checked docker @('push', $image)
}

[ordered]@{
    image = $image
    tag = $ImageTag
    mavenVerified = $true
    localImageBuilt = $true
    pushed = [bool]$Push
} | ConvertTo-Json
