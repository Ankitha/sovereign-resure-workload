package com.sovereignrescue.clonerecovery.model;

import java.util.List;

/**
 * A hash-chained, signed bundle of evidence artifacts, following the same
 * {@code sha256:<hex>} chained-hash pattern used by {@code orders-api}'s
 * {@code EvidenceService} (previousHash of the first artifact is 64 zeros).
 */
public record SealedEvidencePackage(
        List<EvidenceArtifact> artifacts,
        String packageHash,
        String signature,
        String previousHash) {
}
