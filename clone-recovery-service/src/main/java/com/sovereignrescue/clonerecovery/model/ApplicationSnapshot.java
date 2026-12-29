package com.sovereignrescue.clonerecovery.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A read-only capture of the original, running application. Never contains secret
 * <em>values</em> -- only the names of the secrets it uses -- so this record itself is safe
 * to log, store, or hand to a clone factory.
 */
public record ApplicationSnapshot(
        String applicationId,
        String imageReference,
        String imageDigest,
        String configHash,
        Instant capturedAt,
        List<DependencySpec> dependencies,
        Set<String> secretNames,
        Map<String, String> metadata) {
}
