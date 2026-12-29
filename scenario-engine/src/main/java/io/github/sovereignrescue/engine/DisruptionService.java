package io.github.sovereignrescue.engine;

import io.github.sovereignrescue.execution.SafeScenarioExecutor;
import io.github.sovereignrescue.execution.ScenarioActionAdapter;
import io.github.sovereignrescue.execution.ScenarioActionAdapter.ExecutionContext;
import io.github.sovereignrescue.model.Domain.*;
import io.github.sovereignrescue.policy.PolicySafetyEvaluator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class DisruptionService {
    private final GraphProjectionEngine projectionEngine = new GraphProjectionEngine();
    private final PolicySafetyEvaluator policyEvaluator = new PolicySafetyEvaluator();
    private final SafeScenarioExecutor executor = new SafeScenarioExecutor();

    public DisruptionResult simulate(
            String runId, DependencyGraph graph, SovereignPolicy policy,
            ScenarioDefinition scenario, ScenarioActionAdapter adapter,
            ExecutionContext context) {
        ProjectionResult projection = projectionEngine.project(graph, scenario);
        ScenarioApplicability applicability = applicability(projection);
        ImpactSummary impactSummary = impactSummary(graph, projection);
        PolicySafetyEvaluation safety = policyEvaluator.evaluate(graph, policy, scenario, projection);
        List<AuditEvent> audit = new ArrayList<>();
        SafeScenarioExecutor.ExecutionOutcome execution = null;
        if (!applicability.applicable()) {
            audit.add(new AuditEvent(Instant.now(), runId, AuditEventType.REJECTED,
                    scenario.id(), adapter.name(), OperationalStatus.FAILED, null,
                    "Scenario selected no targets in this graph", java.util.Map.of()));
        } else if (!safety.eligible()) {
            audit.add(new AuditEvent(Instant.now(), runId, AuditEventType.REJECTED,
                    scenario.id(), adapter.name(), OperationalStatus.FAILED, null,
                    "Policy execution constraints rejected the scenario", java.util.Map.of()));
        } else {
            execution = executor.run(scenario, adapter, context);
            audit.addAll(execution.auditEvents());
        }
        boolean rollbackPerformed = execution != null && execution.rollbackPerformed();
        boolean success = execution == null ? false : execution.success();
        CleanupSummary cleanup = new CleanupSummary(scenario.cleanupMetadata(),
                adapter.liveCapable(), rollbackPerformed,
                success && adapter.liveCapable() && !context.dryRun()
                        ? "Impact verified, rollback completed, and recovery verified"
                        : success ? "Logical projection completed; source graph remains unchanged"
                        : rollbackPerformed ? "Adapter rollback and recovery verification were attempted"
                        : "No infrastructure state was changed");
        return new DisruptionResult("1.0", runId, Instant.now(), graph.schemaVersion(),
                policy.id(), scenario.id(), applicability, projection, impactSummary,
                safety, cleanup, audit);
    }

    private static ScenarioApplicability applicability(ProjectionResult projection) {
        Set<String> nodes = new LinkedHashSet<>();
        Set<String> edges = new LinkedHashSet<>();
        projection.appliedActions().forEach(action -> {
            nodes.addAll(action.selectedNodeIds());
            edges.addAll(action.selectedEdgeIds());
        });
        boolean applicable = !nodes.isEmpty() || !edges.isEmpty();
        List<String> reasons = applicable
                ? List.of("Scenario selected " + nodes.size() + " node(s) and "
                        + edges.size() + " edge(s)")
                : List.of("No action selector matched this dependency graph");
        return new ScenarioApplicability(applicable, reasons, nodes, edges);
    }

    private static ImpactSummary impactSummary(
            DependencyGraph graph, ProjectionResult projection) {
        Set<String> directNodes = new LinkedHashSet<>(projection.unavailableNodeIds());
        directNodes.addAll(projection.degradedNodeIds());
        Set<String> transitiveNodes = projection.phaseImpacts().values().stream()
                .flatMap(impact -> impact.affectedNodeIds().stream())
                .filter(id -> !directNodes.contains(id))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> affected = new LinkedHashSet<>(directNodes);
        affected.addAll(transitiveNodes);
        Set<String> services = graph.nodes().stream()
                .filter(node -> node.type() == NodeType.SERVICE && affected.contains(node.id()))
                .map(GraphNode::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> fallbacks = projection.phaseImpacts().values().stream()
                .flatMap(impact -> impact.brokenDependencies().stream())
                .filter(BrokenDependency::fallbackUsed)
                .map(BrokenDependency::edgeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new ImpactSummary(directNodes, projection.unavailableEdgeIds(),
                transitiveNodes, services, fallbacks);
    }
}
