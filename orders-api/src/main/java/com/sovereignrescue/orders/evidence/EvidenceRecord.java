package com.sovereignrescue.orders.evidence;

import java.time.Duration;
import java.time.Instant;

/**
 * One sealed entry in the append-only evidence ledger.
 *
 * <p>Each record hashes its own observation together with the hash of the
 * record before it, so the ledger forms a simple hash chain: tampering with
 * or deleting any past entry changes every hash after it, which is what makes
 * the ledger tamper-evident rather than merely append-only in name.
 *
 * <p>{@code result} inverts for dependencies that cross the sovereign
 * boundary: a reachable external dependency is an active violation ({@link
 * #RESULT_FAIL}), while an unreachable one proves the boundary is holding
 * ({@link #RESULT_PASS}). For in-boundary dependencies the ordinary sense
 * applies — reachable is a pass, unreachable is a fail.
 */
public record EvidenceRecord(
        long sequence,
        String dependencyId,
        boolean reachable,
        boolean crossesBoundary,
        boolean activeBoundaryViolation,
        String result,
        String level,
        double baseConfidence,
        String observation,
        Instant observedAt,
        Instant sealedAt,
        Instant expiresAt,
        String previousHash,
        String hash) {

    /** The observation is exactly what the boundary requires. */
    public static final String RESULT_PASS = "pass";

    /** The observation contradicts what the boundary requires. */
    public static final String RESULT_FAIL = "fail";

    /** Evidence produced by a probe executed at record time, not replayed or declared. */
    public static final String LEVEL_LIVE = "live";

    /** How long a live observation is trusted before it must be re-probed. */
    public static final Duration LIVE_TTL = Duration.ofMinutes(5);
}
