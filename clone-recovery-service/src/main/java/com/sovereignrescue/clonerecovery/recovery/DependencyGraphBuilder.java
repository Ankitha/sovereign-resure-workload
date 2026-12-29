package com.sovereignrescue.clonerecovery.recovery;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import io.github.sovereignrescue.model.Domain.DependencyGraph;
import io.github.sovereignrescue.model.Domain.GraphEdge;
import io.github.sovereignrescue.model.Domain.GraphNode;
import io.github.sovereignrescue.model.Domain.NodeType;
import io.github.sovereignrescue.model.Domain.RelationshipType;
import io.github.sovereignrescue.model.Domain.SovereignPolicy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a clone's {@link ApplicationSnapshot} into the {@code DependencyGraph} and
 * {@code SovereignPolicy} inputs {@code scenario-engine}'s {@code DisruptionService} expects.
 * This is the seam that lets the recovery-test stage reuse scenario-engine's dependency-impact
 * logic instead of duplicating it.
 */
@Component
public class DependencyGraphBuilder {

    public DependencyGraph buildGraph(ApplicationSnapshot snapshot) {
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();

        nodes.add(new GraphNode(snapshot.applicationId(), snapshot.applicationId(), NodeType.SERVICE,
                BoundaryLocation.INTERNAL, io.github.sovereignrescue.model.Domain.Criticality.CRITICAL,
                true, java.util.Set.of(), Map.of("imageDigest", snapshot.imageDigest()), null));

        for (DependencySpec dep : snapshot.dependencies()) {
            Map<String, String> metadata = new LinkedHashMap<>();
            if (dep.endpoint() != null) {
                metadata.put("endpoint", dep.endpoint());
            }
            nodes.add(new GraphNode(dep.id(), dep.name(), dep.type(), dep.boundaryLocation(),
                    dep.criticality(), true, java.util.Set.of(), metadata, null));

            edges.add(new GraphEdge(snapshot.applicationId() + "-to-" + dep.id(), snapshot.applicationId(), dep.id(),
                    relationshipFor(dep.type()), dep.criticalPhases(),
                    dep.boundaryLocation() == BoundaryLocation.EXTERNAL, dep.required(), dep.fallbackId(), Map.of()));
        }

        return new DependencyGraph("1.0", nodes, edges);
    }

    public SovereignPolicy buildPolicy(ApplicationSnapshot snapshot) {
        // No execution-constraint rules are configured: scenario-engine's own built-in
        // "scenario must be LOGICAL_ONLY" check is the only gate we rely on here, since this
        // service only ever runs logical, non-mutating disruption projections against clones.
        return new SovereignPolicy("1.0", "clone-recovery-policy", "Clone recovery default policy",
                BoundaryLocation.INTERNAL, List.of(),
                Map.of("applicationId", snapshot.applicationId()));
    }

    private RelationshipType relationshipFor(NodeType type) {
        return switch (type) {
            case ARTIFACT_REGISTRY -> RelationshipType.FETCHES_ARTIFACT_FROM;
            case PACKAGE_FEED -> RelationshipType.FETCHES_PACKAGE_FROM;
            case IDENTITY -> RelationshipType.AUTHENTICATES_WITH;
            case MONITORING -> RelationshipType.MONITORED_BY;
            case BACKUP -> RelationshipType.RESTORES_FROM;
            case SECRET_KEY -> RelationshipType.READS_SECRET_FROM;
            default -> RelationshipType.DEPENDS_ON;
        };
    }
}
