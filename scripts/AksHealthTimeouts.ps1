Set-StrictMode -Version Latest

$AksReadinessRequestTimeoutSeconds = 10
$AksReadinessPollAttempts = 12
$AksReadinessPollDelayMilliseconds = 500

$AksReadinessPollUpperBoundSeconds =
    $AksReadinessPollAttempts * (
        $AksReadinessRequestTimeoutSeconds + ($AksReadinessPollDelayMilliseconds / 1000)
    )
if ($AksReadinessPollUpperBoundSeconds -gt 300) {
    throw 'Readiness polling must remain within the 300-second rollout bound.'
}
