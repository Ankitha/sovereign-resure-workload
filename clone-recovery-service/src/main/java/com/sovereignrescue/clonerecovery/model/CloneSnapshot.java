package com.sovereignrescue.clonerecovery.model;

import java.time.Instant;
import java.util.List;

/**
 * A sanitized, isolated copy of an {@link ApplicationSnapshot}. Secret values are never
 * copied from the original -- only fresh, test-only credentials are generated -- and every
 * external dependency endpoint is replaced with a mock so the clone cannot reach, and cannot
 * be mistaken for, the real world.
 */
public record CloneSnapshot(
        String cloneId,
        String sourceApplicationId,
        ApplicationSnapshot snapshot,
        Instant createdAt,
        List<String> sanitizationActions) {
}
