Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path (Split-Path -Parent $PSScriptRoot) 'AksOrderResponses.ps1')

$empty = @(ConvertTo-ValidatedOrderList -Response $null)
if ($empty.Count -ne 0) {
    throw 'A null or empty API response must normalize to an empty order list.'
}

$singleton = [pscustomobject]@{ customer = 'Ada'; item = 'Widget'; quantity = 2 }
$singleResult = @(ConvertTo-ValidatedOrderList -Response $singleton)
if ($singleResult.Count -ne 1 -or $singleResult[0].customer -ne 'Ada') {
    throw 'A singleton API object must normalize to a one-item order list.'
}

$arrayResult = @(ConvertTo-ValidatedOrderList -Response @(
    $singleton
    [pscustomobject]@{ customer = 'Grace'; item = 'Gadget'; quantity = 1 }
))
if ($arrayResult.Count -ne 2) {
    throw 'An API array must preserve every order.'
}

$matchingSeed = [pscustomobject]@{ customer = 'Ada'; item = 'Widget'; quantity = 2 }
if (-not (Test-OrderSeedExists -Orders $arrayResult -Seed $matchingSeed)) {
    throw 'An existing matching order must make seeding idempotent.'
}

$unrelatedSeed = [pscustomobject]@{ customer = 'Linus'; item = 'Kernel'; quantity = 1 }
if (Test-OrderSeedExists -Orders $arrayResult -Seed $unrelatedSeed) {
    throw 'Unrelated orders must not suppress a required seed.'
}

$malformedRejected = $false
try {
    ConvertTo-ValidatedOrderList -Response ([pscustomobject]@{
        customer = 'Incomplete'
        item = 'Order'
    }) | Out-Null
}
catch {
    if ($_.Exception.Message -notmatch 'missing required properties quantity') {
        throw
    }
    $malformedRejected = $true
}
if (-not $malformedRejected) {
    throw 'A malformed non-empty API response must fail clearly.'
}

Write-Output 'AKS order response tests passed.'
