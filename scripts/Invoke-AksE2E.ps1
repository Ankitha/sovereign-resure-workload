<#
.SYNOPSIS
Checks original continuously while running the logical Java scenario for recovery only.
#>
[CmdletBinding()]
param(
    [string]$SubscriptionId = '04ca2a8f-1dc9-41de-8903-57451cbefe1a',
    [string]$TenantId = 'f6b400d5-f556-4354-8edd-a59113ba5df3',
    [string]$ResourceGroup = 'rg-sovereign-rescue',
    [string]$OriginalCluster = 'aks-sr-original',
    [string]$RecoveryCluster = 'aks-sr-recovery',
    [string]$OriginalNamespace = 'sr-original',
    [string]$RecoveryNamespace = 'sr-recovery',
    [string]$OriginalKubeconfig = '',
    [string]$RecoveryKubeconfig = '',
    [string]$ScenarioFile = '',
    [string]$Approval = '',
    [string]$ResultsDirectory = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'AksHealthTimeouts.ps1')

function Invoke-Checked {
    param([Parameter(Mandatory)][string]$File, [string[]]$Arguments = @())
    $output = & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File failed with exit code $LASTEXITCODE." }
    return $output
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

function Assert-KubeconfigMatchesCluster {
    param(
        [string]$Kubeconfig,
        [string]$ClusterName,
        [string]$Namespace,
        [string]$Environment
    )
    $cluster = Invoke-Checked az @(
        'aks', 'show', '--subscription', $SubscriptionId, '--resource-group', $ResourceGroup,
        '--name', $ClusterName, '--output', 'json'
    ) | ConvertFrom-Json
    if ($cluster.networkProfile.networkPolicy -cnotin @('azure', 'calico', 'cilium')) {
        throw "AKS cluster '$ClusterName' does not enforce a supported NetworkPolicy provider."
    }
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
    $namespaceObject = Invoke-Checked kubectl @(
        '--kubeconfig', $Kubeconfig, 'get', "namespace/$Namespace", '-o', 'json'
    ) | ConvertFrom-Json
    if ($namespaceObject.metadata.labels.'sovereignrescue.io/environment' -cne $Environment -or
        $namespaceObject.metadata.labels.'sovereignrescue.io/subscription-id' -cne $SubscriptionId -or
        $namespaceObject.metadata.labels.'sovereignrescue.io/cluster-name' -cne $ClusterName) {
        throw "Namespace '$Namespace' identity labels do not match '$ClusterName'."
    }
    return [pscustomobject]@{
        Cluster = $cluster
        Server = $server
        ServerHost = $serverHost
    }
}

function New-RecoveryOperatorKubeconfig {
    param([string]$SourceKubeconfig, [string]$Destination)
    $source = Invoke-Checked kubectl @(
        '--kubeconfig', $SourceKubeconfig, 'config', 'view', '--raw', '--minify', '-o', 'json'
    ) | ConvertFrom-Json
    $token = ((Invoke-Checked kubectl @(
        '--kubeconfig', $SourceKubeconfig, '--namespace', $RecoveryNamespace,
        'create', 'token', 'sovereign-recovery-operator', '--duration=15m'
    )) -join '').Trim()
    if ([string]::IsNullOrWhiteSpace($token)) {
        throw 'Kubernetes did not issue a recovery-operator token.'
    }
    try {
        $config = [ordered]@{
            apiVersion = 'v1'
            kind = 'Config'
            clusters = @([ordered]@{
                name = 'recovery'
                cluster = [ordered]@{
                    server = $source.clusters[0].cluster.server
                    'certificate-authority-data' =
                        $source.clusters[0].cluster.'certificate-authority-data'
                }
            })
            users = @([ordered]@{
                name = 'sovereign-recovery-operator'
                user = [ordered]@{ token = $token }
            })
            contexts = @([ordered]@{
                name = 'recovery'
                context = [ordered]@{
                    cluster = 'recovery'
                    user = 'sovereign-recovery-operator'
                    namespace = $RecoveryNamespace
                }
            })
            'current-context' = 'recovery'
        }
        $config | ConvertTo-Json -Depth 8 |
            Set-Content -LiteralPath $Destination -Encoding UTF8
        Protect-Kubeconfig $Destination
    } finally {
        $token = $null
    }
}

function Get-LocalPort {
    $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try { return ([Net.IPEndPoint]$listener.LocalEndpoint).Port }
    finally { $listener.Stop() }
}

function Test-WorkloadHealth {
    param([string]$Kubeconfig, [string]$Namespace, [string]$Phase)
    $rolloutHealthy = $true
    try {
        Invoke-Checked kubectl @(
            '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'rollout', 'status',
            'deployment/orders-api', '--timeout=30s'
        ) | Out-Null
    } catch { $rolloutHealthy = $false }

    $port = Get-LocalPort
    $stdout = Join-Path $ResultsDirectory "$Phase-portforward.log"
    $stderr = "$stdout.err"
    $process = Start-Process kubectl -ArgumentList @(
        '--kubeconfig', $Kubeconfig, '--namespace', $Namespace, 'port-forward',
        'deployment/orders-api', "$port`:8080", '--address', '127.0.0.1'
    ) -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $apiStatus = 'UNREACHABLE'
    try {
        for ($attempt = 0; $attempt -lt $AksReadinessPollAttempts; $attempt++) {
            if ($process.HasExited) { break }
            try {
                $health = Invoke-RestMethod `
                    -Uri "http://127.0.0.1:$port/actuator/health/readiness" `
                    -TimeoutSec $AksReadinessRequestTimeoutSeconds
                $apiStatus = [string]$health.status
                break
            } catch {
                if ($attempt + 1 -lt $AksReadinessPollAttempts) {
                    Start-Sleep -Milliseconds $AksReadinessPollDelayMilliseconds
                }
            }
        }
    } finally {
        if (-not $process.HasExited) {
            Stop-Process -Id $process.Id -Force
            $process.WaitForExit()
        }
    }
    return [ordered]@{
        phase = $Phase
        checkedAtUtc = [DateTime]::UtcNow.ToString('o')
        rolloutReady = $rolloutHealthy
        apiStatus = $apiStatus
        healthy = ($rolloutHealthy -and $apiStatus -eq 'UP')
    }
}

function Restore-Recovery {
    param([string]$BaselineRevision, [int]$BaselineReplicas)
    $action = 'rollout-status'
    $succeeded = $false
    try {
        Invoke-Checked kubectl @(
            '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
            'scale', 'deployment/orders-api', "--replicas=$BaselineReplicas"
        ) | Out-Null
        $currentRevision = (Invoke-Checked kubectl @(
            '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
            'get', 'deployment/orders-api',
            '-o', 'jsonpath={.metadata.annotations.deployment\.kubernetes\.io/revision}'
        )).Trim()
        if ($currentRevision -ne $BaselineRevision) {
            $action = "rollout-undo-to-$BaselineRevision"
            Invoke-Checked kubectl @(
                '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                'rollout', 'undo', 'deployment/orders-api', "--to-revision=$BaselineRevision"
            ) | Out-Null
        }

        try {
            Invoke-Checked kubectl @(
                '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                'rollout', 'status', 'deployment/orders-api', '--timeout=180s'
            ) | Out-Null
        } catch {
            if ($action -eq 'rollout-status') {
                $action = 'rollout-undo-last-known'
                Invoke-Checked kubectl @(
                    '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                    'rollout', 'undo', 'deployment/orders-api'
                ) | Out-Null
                Invoke-Checked kubectl @(
                    '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                    'rollout', 'status', 'deployment/orders-api', '--timeout=180s'
                ) | Out-Null
            } else { throw }
        }
        $succeeded = $true
    } catch {
        return [ordered]@{ attempted = $true; action = $action; succeeded = $false; error = $_.Exception.Message }
    }
    return [ordered]@{ attempted = $true; action = $action; succeeded = $succeeded }
}

function Restore-RecoveryPolicies {
    $names = @(
        'default-deny',
        'allow-orders-dns-egress',
        'allow-orders-dependencies',
        'allow-orders-client-egress'
    )
    $missing = @()
    try {
        foreach ($name in $names) {
            & kubectl --kubeconfig $RecoveryKubeconfig --namespace $RecoveryNamespace `
                get "networkpolicy/$name" --output name 2>$null | Out-Null
            if ($LASTEXITCODE -ne 0) { $missing += $name }
        }
        if ($missing.Count -gt 0) {
            Invoke-Checked kubectl @(
                '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                'apply', '-f', (Join-Path $repoRoot 'k8s\aks\base\network-policy.yaml')
            ) | Out-Null
        }
        foreach ($name in $names) {
            Invoke-Checked kubectl @(
                '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
                'get', "networkpolicy/$name"
            ) | Out-Null
        }
        return [ordered]@{
            checked = $true
            restored = @($missing)
            succeeded = $true
        }
    } catch {
        return [ordered]@{
            checked = $true
            restored = @($missing)
            succeeded = $false
            error = $_.Exception.Message
        }
    }
}

if ($Approval -cne 'RUN-RECOVERY-SCENARIO') {
    throw 'E2E execution requires -Approval RUN-RECOVERY-SCENARIO.'
}
if ($SubscriptionId -cne '04ca2a8f-1dc9-41de-8903-57451cbefe1a' -or
    $TenantId -cne 'f6b400d5-f556-4354-8edd-a59113ba5df3' -or
    $ResourceGroup -cne 'rg-sovereign-rescue' -or
    $OriginalCluster -cne 'aks-sr-original' -or
    $RecoveryCluster -cne 'aks-sr-recovery') {
    throw 'E2E targets must exactly match the approved Sovereign Rescue Azure resources.'
}
if ($OriginalNamespace -cne 'sr-original' -or $RecoveryNamespace -cne 'sr-recovery') {
    throw 'Only sr-original and sr-recovery are approved.'
}
$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $ScenarioFile) {
    $ScenarioFile = Join-Path $repoRoot 'scenario-engine\samples\live-scenarios\deployment-scale-zero.yaml'
}
if (-not $OriginalKubeconfig) { $OriginalKubeconfig = Join-Path $repoRoot '.aks-runtime\original.kubeconfig' }
if (-not $RecoveryKubeconfig) { $RecoveryKubeconfig = Join-Path $repoRoot '.aks-runtime\recovery.kubeconfig' }
if (-not $ResultsDirectory) {
    $ResultsDirectory = Join-Path $repoRoot ('.aks-results\' + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ'))
}
New-Item -ItemType Directory -Path $ResultsDirectory -Force | Out-Null
$ResultsDirectory = (Resolve-Path $ResultsDirectory).Path
foreach ($path in @($OriginalKubeconfig, $RecoveryKubeconfig)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Kubeconfig not found: $path" }
}
$originalIdentity = Assert-KubeconfigMatchesCluster -Kubeconfig $OriginalKubeconfig `
    -ClusterName $OriginalCluster -Namespace $OriginalNamespace -Environment 'original'
$recoveryIdentity = Assert-KubeconfigMatchesCluster -Kubeconfig $RecoveryKubeconfig `
    -ClusterName $RecoveryCluster -Namespace $RecoveryNamespace -Environment 'recovery'

$originalContext = (Invoke-Checked kubectl @('--kubeconfig', $OriginalKubeconfig, 'config', 'current-context')).Trim()
$recoveryContext = (Invoke-Checked kubectl @('--kubeconfig', $RecoveryKubeconfig, 'config', 'current-context')).Trim()
$originalServer = (Invoke-Checked kubectl @(
    '--kubeconfig', $OriginalKubeconfig, 'config', 'view', '--minify',
    '-o', 'jsonpath={.clusters[0].cluster.server}'
)).Trim()
$recoveryServer = (Invoke-Checked kubectl @(
    '--kubeconfig', $RecoveryKubeconfig, 'config', 'view', '--minify',
    '-o', 'jsonpath={.clusters[0].cluster.server}'
)).Trim()
if ($originalServer -eq $recoveryServer) { throw 'Original and recovery kubeconfigs resolve to the same API server.' }
$operatorKubeconfig = Join-Path $ResultsDirectory 'recovery-operator.kubeconfig'
New-RecoveryOperatorKubeconfig -SourceKubeconfig $RecoveryKubeconfig `
    -Destination $operatorKubeconfig

$baselineRevision = (Invoke-Checked kubectl @(
    '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
    'get', 'deployment/orders-api',
    '-o', 'jsonpath={.metadata.annotations.deployment\.kubernetes\.io/revision}'
)).Trim()
$baselineReplicas = [int](Invoke-Checked kubectl @(
    '--kubeconfig', $RecoveryKubeconfig, '--namespace', $RecoveryNamespace,
    'get', 'deployment/orders-api', '-o', 'jsonpath={.spec.replicas}'
))
$healthChecks = New-Object Collections.ArrayList
[void]$healthChecks.Add((Test-WorkloadHealth -Kubeconfig $OriginalKubeconfig `
    -Namespace $OriginalNamespace -Phase 'original-before'))
if (-not $healthChecks[0].healthy) { throw 'Original is not healthy before the scenario.' }
$recoveryBaselineHealth = Test-WorkloadHealth -Kubeconfig $RecoveryKubeconfig `
    -Namespace $RecoveryNamespace -Phase 'recovery-before'
if (-not $recoveryBaselineHealth.healthy) { throw 'Recovery clone is not healthy before the scenario.' }

$engineJar = Join-Path $repoRoot 'scenario-engine\target\scenario-engine-0.1.0-all.jar'
if (-not (Test-Path -LiteralPath $engineJar)) {
    Invoke-Checked mvn @('-B', '-f', (Join-Path $repoRoot 'scenario-engine\pom.xml'), 'package') | Out-Null
}
$scenarioReport = Join-Path $ResultsDirectory 'recovery-scenario.json'
$stdout = Join-Path $ResultsDirectory 'engine.stdout.log'
$stderr = Join-Path $ResultsDirectory 'engine.stderr.log'
$javaArgs = @(
    '-jar', $engineJar, 'run',
    '--graph', (Join-Path $repoRoot 'scenario-engine\samples\graphs\orders-remediated.yaml'),
    '--policy', (Join-Path $repoRoot 'scenario-engine\samples\policies\strict-sovereign.yaml'),
    '--scenario', $ScenarioFile,
    '--output', $scenarioReport,
    '--subscription-id', $SubscriptionId,
    '--tenant-id', $TenantId,
    '--cluster-resource-id', "/subscriptions/$SubscriptionId/resourceGroups/$ResourceGroup/providers/Microsoft.ContainerService/managedClusters/$RecoveryCluster",
    '--namespace', $RecoveryNamespace,
    '--approval', 'LIVE_GUARDED',
    '--timeout-seconds', '120'
)

$engineExitCode = -1
$recoveryResult = $null
$policyRecoveryResult = $null
$recoveryHealth = $null
$cleanupError = $null
try {
    $previousKubeconfig = $env:KUBECONFIG
    try {
        $env:KUBECONFIG = $operatorKubeconfig
        $engine = Start-Process java -ArgumentList $javaArgs -PassThru -WindowStyle Hidden `
            -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    } finally {
        $env:KUBECONFIG = $previousKubeconfig
    }
    Start-Sleep -Milliseconds 100
    [void]$healthChecks.Add((Test-WorkloadHealth -Kubeconfig $OriginalKubeconfig `
        -Namespace $OriginalNamespace -Phase 'original-during'))
    $engine.WaitForExit()
    $engineExitCode = $engine.ExitCode
} finally {
    try {
        $recoveryResult = Restore-Recovery -BaselineRevision $baselineRevision `
            -BaselineReplicas $baselineReplicas
        $policyRecoveryResult = Restore-RecoveryPolicies
        $recoveryHealth = Test-WorkloadHealth -Kubeconfig $RecoveryKubeconfig `
            -Namespace $RecoveryNamespace -Phase 'recovery-after'
    } catch {
        $cleanupError = 'One or more recovery checks failed: ' + $_.Exception.GetType().Name
    } finally {
        try {
            [void]$healthChecks.Add((Test-WorkloadHealth -Kubeconfig $OriginalKubeconfig `
                -Namespace $OriginalNamespace -Phase 'original-after'))
        } catch {
            $cleanupError = 'Original after-health check failed: ' + $_.Exception.GetType().Name
        }
        Remove-Item -LiteralPath $operatorKubeconfig -Force -ErrorAction SilentlyContinue
    }
}

if ($null -eq $recoveryResult) {
    $recoveryResult = [ordered]@{ attempted = $true; succeeded = $false; error = 'Recovery check did not complete' }
}
if ($null -eq $policyRecoveryResult) {
    $policyRecoveryResult = [ordered]@{ checked = $false; succeeded = $false; error = 'Policy recovery check did not complete' }
}
if ($null -eq $recoveryHealth) {
    $recoveryHealth = [ordered]@{ phase = 'recovery-after'; healthy = $false; apiStatus = 'NOT_CHECKED' }
}

$summary = [ordered]@{
    runAtUtc = [DateTime]::UtcNow.ToString('o')
    mode = 'guarded-live-java-engine'
    scenario = [IO.Path]::GetFileName($ScenarioFile)
    target = [ordered]@{ cluster = $RecoveryCluster; context = $recoveryContext; namespace = $RecoveryNamespace }
    protectedOriginal = [ordered]@{ cluster = $OriginalCluster; context = $originalContext; namespace = $OriginalNamespace }
    originalHealth = @($healthChecks)
    recoveryHealth = @($recoveryBaselineHealth, $recoveryHealth)
    engineExitCode = $engineExitCode
    scenarioReport = [IO.Path]::GetFileName($scenarioReport)
    rollbackRecovery = $recoveryResult
    networkPolicyRecovery = $policyRecoveryResult
    cleanupError = $cleanupError
    liveAdapterRestrictedToRecoveryServiceAccount = $true
}
$summaryPath = Join-Path $ResultsDirectory 'e2e-summary.json'
$summary | ConvertTo-Json -Depth 7 | Set-Content -LiteralPath $summaryPath -Encoding UTF8
$summary | ConvertTo-Json -Depth 7
if ($engineExitCode -ne 0 -or @($healthChecks | Where-Object { -not $_.healthy }).Count -gt 0 -or
    -not $recoveryBaselineHealth.healthy -or -not $recoveryHealth.healthy -or
    -not $recoveryResult.succeeded -or -not $policyRecoveryResult.succeeded -or
    $null -ne $cleanupError) {
    throw "E2E checks did not all pass. See $summaryPath"
}
