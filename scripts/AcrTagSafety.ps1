Set-StrictMode -Version Latest

function Invoke-AzureCliJson {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments
    )

    $output = @(& az @Arguments 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) {
        throw "Azure CLI failed with exit code $LASTEXITCODE while querying ACR."
    }

    try {
        return ($output -join [Environment]::NewLine) | ConvertFrom-Json
    }
    catch {
        throw "Azure CLI returned invalid JSON while querying ACR: $($_.Exception.Message)"
    }
}

function Assert-AcrTagAvailable {
    param(
        [Parameter(Mandatory)]
        [string]$SubscriptionId,
        [Parameter(Mandatory)]
        [string]$AcrName,
        [Parameter(Mandatory)]
        [string]$ImageRepository,
        [Parameter(Mandatory)]
        [string]$ImageTag,
        [scriptblock]$AzureCliJsonInvoker = ${function:Invoke-AzureCliJson}
    )

    $listArguments = @(
        'acr', 'repository', 'list',
        '--subscription', $SubscriptionId,
        '--name', $AcrName,
        '--output', 'json',
        '--only-show-errors'
    )
    $repositories = @(& $AzureCliJsonInvoker -Arguments $listArguments)
    if ($repositories -cnotcontains $ImageRepository) {
        return
    }

    $tagArguments = @(
        'acr', 'repository', 'show-tags',
        '--subscription', $SubscriptionId,
        '--name', $AcrName,
        '--repository', $ImageRepository,
        '--output', 'json',
        '--only-show-errors'
    )
    $existingTags = @(& $AzureCliJsonInvoker -Arguments $tagArguments)
    if ($existingTags -ccontains $ImageTag) {
        throw "Refusing to overwrite existing ACR tag '$ImageTag'."
    }
}
