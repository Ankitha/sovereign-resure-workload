<#
.SYNOPSIS
Safely acquires separate kubeconfigs, verifies both AKS identities/AcrPull, then deploys and seeds.
#>
[CmdletBinding()]
param(
    [string]$SubscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a',
    [string]$TenantId = 'f6b400d5-f556-4354-8edd-a59113ba5df3',
    [string]$ResourceGroup = 'rg-sovereign-rescue',
    [string]$OriginalCluster = 'aks-sr-original',
    [string]$RecoveryCluster = 'aks-sr-recovery',
    [string]$AcrName = 'acrsrprilnu01',
    [string]$OriginalNamespace = 'sr-original',
    [string]$RecoveryNamespace = 'sr-recovery',
    [Parameter(Mandatory)][string]$ImageTag,
    [string]$Approval = '',
    [string]$RuntimeDirectory = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'AksHealthTimeouts.ps1')
. (Join-Path $PSScriptRoot 'AksOrderResponses.ps1')

function Invoke-Checked {
    param([Parameter(Mandatory)][string]$File, [string[]]$Arguments = @())
    $output = & $File @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$File failed with exit code $LASTEXITCODE."
    }
    return $output
}

function Assert-ApprovedInputs {
    $subscription = [Guid]::Empty
    $tenant = [Guid]::Empty
    if (-not [Guid]::TryParse($SubscriptionId, [ref]$subscription) -or
        -not [Guid]::TryParse($TenantId, [ref]$tenant)) {
        throw 'Complete subscription and tenant GUIDs are required; approved values were abbreviated.'
    }
    if ($Approval -cne 'DEPLOY-AKS-WORKLOADS') {
        throw 'Deployment requires -Approval DEPLOY-AKS-WORKLOADS.'
    }
    if ($SubscriptionId -cne '04ca2a8f-1dc9-41de-8903-57451cbefe1a' -or
        $TenantId -cne 'f6b400d5-f556-4354-8edd-a59113ba5df3' -or
        $ResourceGroup -cne 'rg-sovereign-rescue' -or
        $OriginalCluster -cne 'aks-sr-original' -or
        $RecoveryCluster -cne 'aks-sr-recovery' -or
        $AcrName -cne 'acrsrprilnu01') {
        throw 'Deployment targets must exactly match the approved Sovereign Rescue Azure resources.'
    }
    if ($OriginalNamespace -cne 'sr-original' -or $RecoveryNamespace -cne 'sr-recovery') {
        throw 'This asset set is restricted to namespaces sr-original and sr-recovery.'
    }
    if ($ImageTag -notmatch '^(git-[0-9a-f]{40}|sha256-[0-9a-f]{64})$') {
        throw 'ImageTag must be git-<40-hex-commit> or sha256-<64-hex-digest>.'
    }
}

function Protect-Kubeconfig {
    param([string]$Path)
    $acl = Get-Acl -LiteralPath $Path
    $acl.SetAccessRuleProtection($true, $false)
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    $rule = New-Object -TypeName Security.AccessControl.FileSystemAccessRule `
        -ArgumentList $identity, 'FullControl', 'Allow'
    $acl.SetAccessRule($rule)
    Set-Acl -LiteralPath $Path -AclObject $acl
}

function Get-VerifiedCluster {
    param([string]$ClusterName, [string]$Kubeconfig)
    $arm = Invoke-Checked az @(
        'aks', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
        '--name', $ClusterName, '--output', 'json'
    ) | ConvertFrom-Json

    Invoke-Checked az @(
        'aks', 'get-credentials', '--subscription', $SubscriptionId,
        '--resource-group', $ResourceGroup, '--name', $ClusterName,
        '--file', $Kubeconfig, '--overwrite-existing'
    ) | Out-Null
    Invoke-Checked kubelogin @(
        'convert-kubeconfig', '--login', 'azurecli', '--kubeconfig', $Kubeconfig
    ) | Out-Null
    Protect-Kubeconfig $Kubeconfig

    $context = (Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'config', 'current-context'
    )).Trim()
    $server = (Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'config', 'view', '--minify',
        '-o', 'jsonpath={.clusters[0].cluster.server}'
    )).Trim()
    $serverHost = ([Uri]$server).DnsSafeHost
    $expectedHosts = @($arm.fqdn, $arm.privateFqdn) |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    if ($expectedHosts -notcontains $serverHost) {
        throw "Kubernetes API endpoint for '$ClusterName' does not match its ARM identity."
    }
    if ($arm.networkProfile.networkPolicy -cnotin @('azure', 'calico', 'cilium')) {
        throw "AKS cluster '$ClusterName' does not enforce a supported NetworkPolicy provider."
    }
    $apiVersion = Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'get', '--raw=/version'
    ) | ConvertFrom-Json
    $systemNamespaceUid = (Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'get', 'namespace', 'kube-system',
        '-o', 'jsonpath={.metadata.uid}'
    )).Trim()

    return [pscustomobject]@{
        Name = $ClusterName
        ArmId = $arm.id
        Endpoint = $serverHost
        Context = $context
        GitVersion = $apiVersion.gitVersion
        SystemNamespaceUid = $systemNamespaceUid
        KubeletObjectId = $arm.identityProfile.kubeletidentity.objectId
        NetworkPolicy = $arm.networkProfile.networkPolicy
        Kubeconfig = $Kubeconfig
    }
}

function Assert-AcrPull {
    param($Cluster, $Acr)
    $assignments = Invoke-Checked az @(
        'role', 'assignment', 'list', '--subscription', $SubscriptionId,
        '--assignee-object-id', $Cluster.KubeletObjectId, '--scope', $Acr.id,
        '--include-inherited', '--output', 'json'
    ) | ConvertFrom-Json
    $hasAcrPull = @($assignments | Where-Object {
        $_.roleDefinitionName -eq 'AcrPull'
    }).Count -gt 0
    if (-not $hasAcrPull) {
        throw "Kubelet identity for '$($Cluster.Name)' has no effective AcrPull assignment on '$AcrName'."
    }
}

function New-DatabaseSecret {
    param([string]$Kubeconfig, [string]$Namespace)
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $password = [Convert]::ToBase64String($bytes)
    $username = 'orders_' + ([Guid]::NewGuid().ToString('N'))
    try {
        $secret = [ordered]@{
            apiVersion = 'v1'
            kind = 'Secret'
            metadata = [ordered]@{ name = 'orders-db'; namespace = $Namespace }
            type = 'Opaque'
            data = [ordered]@{
                DB_USER = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($username))
                DB_PASSWORD = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($password))
            }
        } | ConvertTo-Json -Depth 6 -Compress
        $secret | & kubectl --kubeconfig $Kubeconfig apply -f - | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to apply runtime secret in '$Namespace'." }
    } finally {
        $password = $null
        $username = $null
        [Array]::Clear($bytes, 0, $bytes.Length)
    }
}

function Invoke-PodSeed {
    param([string]$Kubeconfig, [string]$Namespace, [string]$Pod, [object[]]$Seeds)
    $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $port = ([Net.IPEndPoint]$listener.LocalEndpoint).Port
    $listener.Stop()
    $stdout = Join-Path $RuntimeDirectory "$Namespace-$($Pod.Replace('/', '-'))-portforward.log"
    $stderr = "$stdout.err"
    $process = Start-Process kubectl -ArgumentList @(
        '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'port-forward',
        $Pod, "$port`:8080", '--address', '127.0.0.1'
    ) -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    try {
        $ready = $false
        $lastReadinessError = 'No readiness response was received.'
        for ($attempt = 0; $attempt -lt $AksReadinessPollAttempts; $attempt++) {
            if ($process.HasExited) { throw "Port-forward for '$Pod' exited unexpectedly." }
            try {
                $health = Invoke-RestMethod `
                    -Uri "http://127.0.0.1:$port/actuator/health/readiness" `
                    -TimeoutSec $AksReadinessRequestTimeoutSeconds
                if ($health.status -eq 'UP') { $ready = $true; break }
                $lastReadinessError = "Endpoint returned status '$($health.status)'."
            } catch {
                $lastReadinessError = $_.Exception.Message
            }
            if ($attempt + 1 -lt $AksReadinessPollAttempts) {
                Start-Sleep -Milliseconds $AksReadinessPollDelayMilliseconds
            }
        }
        if (-not $ready) {
            throw "Readiness endpoint for '$Pod' did not report UP after " +
                "$AksReadinessPollAttempts attempts (bounded to " +
                "$AksReadinessPollUpperBoundSeconds seconds). Last result: $lastReadinessError"
        }
        $response = Invoke-RestMethod -Uri "http://127.0.0.1:$port/orders" -TimeoutSec 5
        $existing = @(ConvertTo-ValidatedOrderList -Response $response)
        foreach ($seed in $Seeds) {
            if (-not (Test-OrderSeedExists -Orders $existing -Seed $seed)) {
                $body = $seed | ConvertTo-Json -Compress
                Invoke-RestMethod -Uri "http://127.0.0.1:$port/orders" -Method Post `
                    -ContentType 'application/json' -Body $body -TimeoutSec 5 | Out-Null
                $existing += $seed
            }
        }
    } finally {
        if (-not $process.HasExited) {
            Stop-Process -Id $process.Id -Force
            $process.WaitForExit()
        }
    }
}

function Deploy-Environment {
    param([string]$Name, [string]$Kubeconfig, [string]$Namespace, [string]$Overlay)
    Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'apply', '-f', (Join-Path $Overlay 'namespace.yaml')
    ) | Out-Null
    New-DatabaseSecret -Kubeconfig $Kubeconfig -Namespace $Namespace

    $rendered = (Invoke-Checked kubectl @('kustomize', $Overlay)) -join [Environment]::NewLine
    $rendered = $rendered.Replace('<immutable-tag>', $ImageTag)
    if ($rendered.Contains('<immutable-tag>')) { throw "Image placeholder remains in $Name render." }
    $renderPath = Join-Path $RuntimeDirectory "$Name-rendered.yaml"
    [IO.File]::WriteAllText($renderPath, $rendered, (New-Object Text.UTF8Encoding($false)))
    Invoke-Checked kubectl @('--kubeconfig', $Kubeconfig, 'apply', '-f', $renderPath) | Out-Null
    Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'rollout', 'status',
        'deployment/orders-api', '--timeout=300s'
    ) | Out-Null

    $seedJson = (Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'get',
        'configmap/orders-api-seed', '-o', 'jsonpath={.data.seed\.json}'
    )) -join ''
    $seeds = @($seedJson | ConvertFrom-Json)
    $pods = @(Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'get', 'pods',
        '--selector', 'app.kubernetes.io/name=orders-api', '-o', 'name'
    ))
    if ($pods.Count -ne 2) { throw "Expected two orders-api pods in '$Namespace'." }
    foreach ($pod in $pods) {
        Invoke-PodSeed -Kubeconfig $Kubeconfig -Namespace $Namespace -Pod $pod -Seeds $seeds
    }
    return [ordered]@{ environment = $Name; namespace = $Namespace; readyPods = $pods.Count; seededPods = $pods.Count }
}

Assert-ApprovedInputs
$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $RuntimeDirectory) { $RuntimeDirectory = Join-Path $repoRoot '.aks-runtime' }
New-Item -ItemType Directory -Path $RuntimeDirectory -Force | Out-Null
$RuntimeDirectory = (Resolve-Path $RuntimeDirectory).Path

$account = Invoke-Checked az @(
    'account', 'show', '--subscription', $SubscriptionId, '--output', 'json'
) | ConvertFrom-Json
if ($account.id -ne $SubscriptionId -or $account.tenantId -ne $TenantId) {
    throw 'Azure account does not match the approved subscription and tenant.'
}
$acr = Invoke-Checked az @(
    'acr', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
    '--name', $AcrName, '--output', 'json'
) | ConvertFrom-Json

$original = Get-VerifiedCluster -ClusterName $OriginalCluster `
    -Kubeconfig (Join-Path $RuntimeDirectory 'original.kubeconfig')
$recovery = Get-VerifiedCluster -ClusterName $RecoveryCluster `
    -Kubeconfig (Join-Path $RuntimeDirectory 'recovery.kubeconfig')
Assert-AcrPull -Cluster $original -Acr $acr
Assert-AcrPull -Cluster $recovery -Acr $acr

$deployments = @(
    Deploy-Environment -Name 'original' -Kubeconfig $original.Kubeconfig `
        -Namespace $OriginalNamespace -Overlay (Join-Path $repoRoot 'k8s\aks\overlays\original')
    Deploy-Environment -Name 'recovery' -Kubeconfig $recovery.Kubeconfig `
        -Namespace $RecoveryNamespace -Overlay (Join-Path $repoRoot 'k8s\aks\overlays\recovery')
)

$result = [ordered]@{
    completedAtUtc = [DateTime]::UtcNow.ToString('o')
    subscriptionId = $SubscriptionId
    tenantId = $TenantId
    image = "$AcrName.azurecr.io/orders-api`:$ImageTag"
    acrPullVerifiedFor = @($original.Name, $recovery.Name)
    clusters = @(
        [ordered]@{ name = $original.Name; armId = $original.ArmId; apiEndpoint = $original.Endpoint; context = $original.Context; apiVersion = $original.GitVersion; kubeSystemUid = $original.SystemNamespaceUid; networkPolicy = $original.NetworkPolicy }
        [ordered]@{ name = $recovery.Name; armId = $recovery.ArmId; apiEndpoint = $recovery.Endpoint; context = $recovery.Context; apiVersion = $recovery.GitVersion; kubeSystemUid = $recovery.SystemNamespaceUid; networkPolicy = $recovery.NetworkPolicy }
    )
    deployments = $deployments
}
$resultPath = Join-Path $RuntimeDirectory 'deployment-result.json'
$result | ConvertTo-Json -Depth 7 | Set-Content -LiteralPath $resultPath -Encoding UTF8
$result | ConvertTo-Json -Depth 7
