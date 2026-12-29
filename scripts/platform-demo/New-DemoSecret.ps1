[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Context,
    [switch]$Apply
)
$ErrorActionPreference = 'Stop'
if (-not $Apply) {
    throw 'No changes made. Review the context and pass -Apply to create a random demo database secret.'
}
$bytes = [byte[]]::new(32)
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $rng.GetBytes($bytes)
    $secret = @{
        apiVersion = 'v1'
        kind = 'Secret'
        metadata = @{ name = 'orders-db'; namespace = 'sovereign-demo' }
        type = 'Opaque'
        stringData = @{ DB_USER = 'orders_demo'; DB_PASSWORD = [Convert]::ToBase64String($bytes) }
    }
    # Create, never replace: rotating this secret alone would break an initialized database.
    $secret | ConvertTo-Json -Depth 5 -Compress | kubectl --context $Context create -f -
    if ($LASTEXITCODE -ne 0) { throw 'Secret creation failed. Existing credentials were not replaced.' }
} finally {
    [Array]::Clear($bytes, 0, $bytes.Length)
    $secret = $null
    $rng.Dispose()
}
