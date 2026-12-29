package com.sovereignrescue.clonerecovery.model;

import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import io.github.sovereignrescue.model.Domain.Criticality;
import io.github.sovereignrescue.model.Domain.NodeType;
import io.github.sovereignrescue.model.Domain.RecoveryPhase;

import java.util.Set;

/**
 * One dependency the application relies on, expressed with the same vocabulary
 * {@code scenario-engine} uses for its dependency graph so a snapshot can be turned into a
 * {@link io.github.sovereignrescue.model.Domain.DependencyGraph} without a lossy translation
 * step.
 */
public record DependencySpec(
        String id,
        String name,
        NodeType type,
        BoundaryLocation boundaryLocation,
        Criticality criticality,
        boolean required,
        String fallbackId,
        Set<RecoveryPhase> criticalPhases,
        String endpoint) {
}
