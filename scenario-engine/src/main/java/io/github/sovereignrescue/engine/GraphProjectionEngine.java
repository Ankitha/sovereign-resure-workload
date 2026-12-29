package io.github.sovereignrescue.engine;

import io.github.sovereignrescue.model.Domain.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public final class GraphProjectionEngine {
    public ProjectionResult project(DependencyGraph graph, ScenarioDefinition scenario) {
        Map<String, GraphNode> nodes = graph.nodes().stream()
                .collect(Collectors.toUnmodifiableMap(GraphNode::id, node -> node));
        Set<String> unavailableNodes = new LinkedHashSet<>();
        Set<String> degradedNodes = new LinkedHashSet<>();
        Set<String> unavailableEdges = new LinkedHashSet<>();
        List<AppliedAction> appliedActions = new ArrayList<>();

        for (ScenarioAction action : scenario.actions()) {
            Set<String> beforeNodes = new LinkedHashSet<>(unavailableNodes);
            Set<String> beforeDegraded = new LinkedHashSet<>(degradedNodes);
            Set<String> beforeEdges = new LinkedHashSet<>(unavailableEdges);
            apply(action, graph, unavailableNodes, degradedNodes, unavailableEdges);
            Set<String> selectedNodes = new LinkedHashSet<>(unavailableNodes);
            selectedNodes.addAll(degradedNodes);
            selectedNodes.removeAll(beforeNodes);
            selectedNodes.removeAll(beforeDegraded);
            Set<String> selectedEdges = new LinkedHashSet<>(unavailableEdges);
            selectedEdges.removeAll(beforeEdges);
            appliedActions.add(new AppliedAction(action.id(), action.type(), selectedNodes,
                    selectedEdges, describe(action)));
        }

        Map<RecoveryPhase, PhaseImpact> impacts = new EnumMap<>(RecoveryPhase.class);
        for (RecoveryPhase phase : RecoveryPhase.values()) {
            impacts.put(phase, analyzePhase(
                    phase, graph, nodes, unavailableNodes, degradedNodes, unavailableEdges));
        }
        return new ProjectionResult(scenario.id(), unavailableNodes, degradedNodes,
                unavailableEdges, impacts, appliedActions);
    }

    private void apply(
            ScenarioAction action, DependencyGraph graph, Set<String> unavailableNodes,
            Set<String> degradedNodes, Set<String> unavailableEdges) {
        ScopeSelector scope = action.scope();
        switch (action.type()) {
            case EDGE_OUTAGE -> unavailableEdges.addAll(selectEdges(graph.edges(), scope));
            case EXTERNAL_NETWORK_LOSS -> graph.edges().stream()
                    .filter(edge -> edge.crossesBoundary()
                            || isExternalTarget(graph.nodes(), edge.to()))
                    .map(GraphEdge::id).forEach(unavailableEdges::add);
            case LATENCY_DEGRADATION -> degradedNodes.addAll(selectNodes(graph.nodes(), scope, node -> true));
            case OPERATOR_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> node.type() == NodeType.OPERATOR));
            case IDENTITY_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> node.type() == NodeType.IDENTITY));
            case REGISTRY_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> node.type() == NodeType.ARTIFACT_REGISTRY));
            case PACKAGE_FEED_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> node.type() == NodeType.PACKAGE_FEED));
            case MONITORING_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> node.type() == NodeType.MONITORING));
            case REGION_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> matchesParameter(node, "region", action.parameters().get("region"))));
            case ZONE_UNAVAILABLE -> unavailableNodes.addAll(selectNodes(
                    graph.nodes(), scope, node -> matchesParameter(node, "zone", action.parameters().get("zone"))));
            case NODE_OUTAGE, KUBERNETES_POD_DELETE, KUBERNETES_DEPLOYMENT_SCALE_ZERO,
                    KUBERNETES_NETWORK_POLICY_ISOLATE, KUBERNETES_DNS_EGRESS_POLICY_REMOVE,
                    CUSTOM -> unavailableNodes.addAll(selectNodes(graph.nodes(), scope, node -> true));
        }
    }

    private static boolean isExternalTarget(List<GraphNode> nodes, String targetId) {
        return nodes.stream().anyMatch(node -> node.id().equals(targetId)
                && node.boundaryLocation() == BoundaryLocation.EXTERNAL);
    }

    private static boolean matchesParameter(GraphNode node, String key, Object value) {
        return value == null || Objects.equals(node.metadata().get(key), String.valueOf(value));
    }

    private static Set<String> selectNodes(
            List<GraphNode> nodes, ScopeSelector scope, Predicate<GraphNode> semanticFilter) {
        return nodes.stream()
                .filter(semanticFilter)
                .filter(node -> scope.nodeIds().isEmpty() || scope.nodeIds().contains(node.id()))
                .filter(node -> scope.nodeTypes().isEmpty() || scope.nodeTypes().contains(node.type()))
                .filter(node -> scope.boundaryLocations().isEmpty()
                        || scope.boundaryLocations().contains(node.boundaryLocation()))
                .filter(node -> scope.capability() == null || node.capabilities().contains(scope.capability()))
                .filter(node -> scope.metadataMatches().entrySet().stream()
                        .allMatch(entry -> Objects.equals(node.metadata().get(entry.getKey()), entry.getValue())))
                .map(GraphNode::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> selectEdges(List<GraphEdge> edges, ScopeSelector scope) {
        return edges.stream()
                .filter(edge -> scope.edgeIds().isEmpty() || scope.edgeIds().contains(edge.id()))
                .map(GraphEdge::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private PhaseImpact analyzePhase(
            RecoveryPhase phase, DependencyGraph graph, Map<String, GraphNode> nodes,
            Set<String> unavailableNodes, Set<String> degradedNodes, Set<String> unavailableEdges) {
        List<GraphEdge> phaseEdges = graph.edges().stream()
                .filter(edge -> edge.criticalPhases().contains(phase))
                .toList();
        Set<String> phaseNodeIds = phaseEdges.stream()
                .flatMap(edge -> java.util.stream.Stream.of(edge.from(), edge.to()))
                .collect(Collectors.toSet());
        Set<String> affected = new LinkedHashSet<>();
        unavailableNodes.stream().filter(phaseNodeIds::contains).forEach(affected::add);
        degradedNodes.stream().filter(phaseNodeIds::contains).forEach(affected::add);
        Set<String> unavailablePathNodes = new HashSet<>(unavailableNodes);
        List<BrokenDependency> broken = new ArrayList<>();

        boolean changed;
        do {
            changed = false;
            for (GraphEdge edge : phaseEdges) {
                boolean primaryFailed = unavailableEdges.contains(edge.id())
                        || unavailableNodes.contains(edge.to()) || unavailablePathNodes.contains(edge.to());
                boolean primaryDegraded = degradedNodes.contains(edge.to())
                        || affected.contains(edge.to()) && !unavailablePathNodes.contains(edge.to());
                if (!edge.isRequired()) continue;
                if (!primaryFailed) {
                    if (primaryDegraded && affected.add(edge.from())) changed = true;
                    continue;
                }
                boolean fallbackUsed = edge.fallbackNodeId() != null
                        && !unavailableNodes.contains(edge.fallbackNodeId())
                        && !degradedNodes.contains(edge.fallbackNodeId());
                if (broken.stream().noneMatch(item -> item.edgeId().equals(edge.id()))) {
                    broken.add(new BrokenDependency(edge.id(), edge.from(), edge.to(), phase,
                            fallbackUsed, edge.fallbackNodeId(), fallbackUsed
                            ? "Primary dependency unavailable; declared fallback is available"
                            : reason(edge, unavailableNodes, unavailableEdges)));
                }
                if (!fallbackUsed) {
                    if (affected.add(edge.from())) changed = true;
                    unavailablePathNodes.add(edge.from());
                }
                if (fallbackUsed && affected.add(edge.from())) changed = true;
            }
        } while (changed);

        List<FailureChain> chains = buildFailureChains(
                phase, graph, nodes, unavailableNodes, unavailableEdges, broken);
        return new PhaseImpact(phase, affected, broken, chains);
    }

    private static String reason(
            GraphEdge edge, Set<String> unavailableNodes, Set<String> unavailableEdges) {
        if (unavailableEdges.contains(edge.id())) return "Dependency connection is unavailable";
        if (unavailableNodes.contains(edge.to())) return "Required dependency is unavailable";
        return "Required downstream recovery path is broken";
    }

    private List<FailureChain> buildFailureChains(
            RecoveryPhase phase, DependencyGraph graph, Map<String, GraphNode> nodes,
            Set<String> unavailableNodes, Set<String> unavailableEdges,
            List<BrokenDependency> broken) {
        Set<String> brokenEdges = broken.stream().filter(item -> !item.fallbackUsed())
                .map(BrokenDependency::edgeId).collect(Collectors.toSet());
        Set<String> fallbackEdges = broken.stream().filter(BrokenDependency::fallbackUsed)
                .map(BrokenDependency::edgeId).collect(Collectors.toSet());
        Map<String, List<GraphEdge>> outgoing = graph.edges().stream()
                .filter(edge -> edge.criticalPhases().contains(phase))
                .collect(Collectors.groupingBy(GraphEdge::from));
        List<FailureChain> chains = new ArrayList<>();
        graph.nodes().stream()
                .filter(node -> node.type() == NodeType.SERVICE)
                .filter(node -> node.criticality() == Criticality.HIGH
                        || node.criticality() == Criticality.CRITICAL)
                .forEach(service -> trace(service.id(), phase, nodes, outgoing, unavailableNodes,
                        unavailableEdges, brokenEdges, fallbackEdges, chains));
        return chains.stream().distinct().toList();
    }

    private void trace(
            String start, RecoveryPhase phase, Map<String, GraphNode> nodes,
            Map<String, List<GraphEdge>> outgoing, Set<String> unavailableNodes,
            Set<String> unavailableEdges, Set<String> brokenEdges, Set<String> fallbackEdges,
            List<FailureChain> output) {
        record PathState(String nodeId, List<String> path) {}
        ArrayDeque<PathState> queue = new ArrayDeque<>();
        queue.add(new PathState(start, List.of(start)));
        Set<String> visitedEdges = new HashSet<>();
        while (!queue.isEmpty()) {
            PathState current = queue.removeFirst();
            for (GraphEdge edge : outgoing.getOrDefault(current.nodeId(), List.of())) {
                if (!visitedEdges.add(edge.id()) || !edge.isRequired()) continue;
                if (fallbackEdges.contains(edge.id())) continue;
                List<String> path = append(current.path(), edge.to());
                if (unavailableEdges.contains(edge.id()) || unavailableNodes.contains(edge.to())
                        || brokenEdges.contains(edge.id())) {
                    String targetName = nodes.containsKey(edge.to()) ? nodes.get(edge.to()).name() : edge.to();
                    String sourceName = nodes.containsKey(start) ? nodes.get(start).name() : start;
                    output.add(new FailureChain(phase, path,
                            sourceName + " cannot complete " + phase.name().toLowerCase()
                                    + " because " + targetName + " is unavailable through " + edge.id(),
                            edge.to()));
                } else if (!current.path().contains(edge.to())) {
                    queue.addLast(new PathState(edge.to(), path));
                }
            }
        }
    }

    private static List<String> append(Collection<String> path, String item) {
        List<String> result = new ArrayList<>(path);
        result.add(item);
        return List.copyOf(result);
    }

    private static String describe(ScenarioAction action) {
        return switch (action.type()) {
            case EXTERNAL_NETWORK_LOSS -> "blocked cross-boundary network paths";
            case LATENCY_DEGRADATION -> "marked matching nodes degraded";
            case EDGE_OUTAGE -> "marked matching edges unavailable";
            default -> "logically marked matching resources unavailable";
        };
    }
}
