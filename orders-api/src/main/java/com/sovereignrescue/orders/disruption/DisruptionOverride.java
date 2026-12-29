package com.sovereignrescue.orders.disruption;

import java.time.Instant;

/**
 * A locally-injected, in-memory override of what {@link
 * com.sovereignrescue.orders.boundary.DependencyProbeService} reports for one
 * declared dependency, until it is cleared.
 */
public record DisruptionOverride(
        String dependencyId,
        boolean reachable,
        String observation,
        String note,
        Instant appliedAt) {
}
