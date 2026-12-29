package com.sovereignrescue.orders.boundary;

import java.time.Instant;
import java.util.List;

/**
 * Outcome of probing one declared dependency at a point in time.
 *
 * <p>This is the raw observation. {@code com.sovereignrescue.orders.evidence}
 * turns it into a sealed, hashed evidence record.
 */
public record ProbeResult(
        String dependencyId,
        String displayName,
        String type,
        String location,
        String endpoint,
        List<String> criticalFor,
        String fallback,
        boolean reachable,
        boolean crossesBoundary,
        String observation,
        long latencyMs,
        Instant observedAt) {

    /**
     * A dependency is a boundary violation when it is reachable from inside the
     * boundary but lives outside it. Reachability is what makes it real: a
     * declared-but-unreachable external endpoint is a broken assumption, while a
     * declared-and-reachable one is an active cross-boundary data path.
     */
    public boolean isActiveBoundaryViolation() {
        return crossesBoundary && reachable;
    }

    /**
     * True when this dependency is required for the given job and neither
     * reachable nor backed by an in-boundary fallback.
     */
    public boolean blocks(String job) {
        boolean required = criticalFor != null && criticalFor.contains(job);
        boolean hasFallback = fallback != null && !fallback.isBlank();
        return required && !reachable && !hasFallback;
    }
}
