package com.sovereignrescue.orders.boundary;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Exposes boundary integrity as a first-class health signal.
 *
 * <p>Registered as {@code sovereignBoundary} and included in the readiness
 * group, so a boundary breach can be made to fail readiness — which in turn
 * makes Kubernetes pull the pod out of service. That is what lets a policy
 * violation produce an observable runtime consequence instead of just a log line.
 *
 * <p>Default behaviour is non-blocking (reports DOWN detail but stays UP) so a
 * baseline run looks healthy while hiding the violation. Set
 * {@code sovereign.fail-readiness-on-critical-run-dependency=true} in the
 * remediated overlay to make it enforcing.
 */
@Component("sovereignBoundary")
public class SovereignBoundaryHealthIndicator implements HealthIndicator {

    private final DependencyProbeService probeService;
    private final SovereignProperties properties;

    public SovereignBoundaryHealthIndicator(DependencyProbeService probeService,
                                            SovereignProperties properties) {
        this.probeService = probeService;
        this.properties = properties;
    }

    @Override
    public Health health() {
        List<ProbeResult> results = probeService.probeAll();

        List<String> violations = results.stream()
                .filter(ProbeResult::isActiveBoundaryViolation)
                .map(ProbeResult::dependencyId)
                .toList();

        List<String> runBlockers = results.stream()
                .filter(r -> r.blocks("run"))
                .map(ProbeResult::dependencyId)
                .toList();

        List<String> recoverBlockers = results.stream()
                .filter(r -> r.blocks("recover"))
                .map(ProbeResult::dependencyId)
                .toList();

        Health.Builder builder = runBlockers.isEmpty() || !properties.isFailReadinessOnCriticalRunDependency()
                ? Health.up()
                : Health.down();

        return builder
                .withDetail("boundaryId", properties.getBoundary().getId())
                .withDetail("activeBoundaryViolations", violations)
                .withDetail("runBlockedBy", runBlockers)
                .withDetail("recoverBlockedBy", recoverBlockers)
                .withDetail("enforcing", properties.isFailReadinessOnCriticalRunDependency())
                .build();
    }
}
