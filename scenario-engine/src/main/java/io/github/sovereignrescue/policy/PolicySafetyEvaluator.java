package io.github.sovereignrescue.policy;

import io.github.sovereignrescue.model.Domain.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public final class PolicySafetyEvaluator {
    public static final String ALLOWED_ACTION_TYPES = "ALLOWED_ACTION_TYPES";
    public static final String ALLOWED_SCENARIO_IDS = "ALLOWED_SCENARIO_IDS";
    public static final String TARGETS_APPROVED = "TARGETS_APPROVED";
    public static final String TARGET_BOUNDARIES = "TARGET_BOUNDARIES";
    public static final String NO_PROHIBITED_CROSS_BOUNDARY = "NO_PROHIBITED_CROSS_BOUNDARY";
    public static final String APPROVED_LOCAL_ARTIFACTS = "APPROVED_LOCAL_ARTIFACTS";
    public static final String AUTHORIZED_LOCAL_OPERATOR = "AUTHORIZED_LOCAL_OPERATOR";
    public static final String LOCAL_IDENTITY = "LOCAL_IDENTITY";
    public static final String SECRETS_KEYS_AVAILABLE = "SECRETS_KEYS_AVAILABLE";
    public static final String BACKUP_AVAILABLE = "BACKUP_AVAILABLE";
    public static final String LOCAL_TELEMETRY = "LOCAL_TELEMETRY";
    public static final String SIGNED_ARTIFACTS = "SIGNED_ARTIFACTS";
    public static final String CUSTOM_METADATA = "CUSTOM_METADATA";

    public PolicySafetyEvaluation evaluate(
            DependencyGraph graph, SovereignPolicy policy, ScenarioDefinition scenario,
            ProjectionResult projection) {
        List<PolicyCheck> checks = new ArrayList<>();
        checks.add(new PolicyCheck("system-safety-classification", "SAFETY_CLASSIFICATION",
                scenario.safetyClassification() == SafetyClassification.LOGICAL_ONLY
                        || scenario.safetyClassification() == SafetyClassification.LIVE_GUARDED
                        ? PolicyCheckStatus.SATISFIED : PolicyCheckStatus.VIOLATED,
                true,
                scenario.safetyClassification() == SafetyClassification.LOGICAL_ONLY
                        ? "Scenario is restricted to logical projection"
                        : scenario.safetyClassification() == SafetyClassification.LIVE_GUARDED
                        ? "Scenario requires guarded live execution"
                        : "DRY_RUN_SAFE is not an executable safety classification",
                List.of(scenario.id())));
        policy.rules().stream()
                .filter(PolicyRule::isEnabled)
                .sorted(Comparator.comparing(PolicyRule::id))
                .map(rule -> evaluateRule(rule, graph, scenario, projection))
                .forEach(checks::add);
        List<String> violations = checks.stream()
                .filter(check -> check.status() == PolicyCheckStatus.VIOLATED)
                .map(check -> check.checkId() + ": " + check.explanation())
                .toList();
        boolean eligible = checks.stream().noneMatch(check ->
                check.executionConstraint() && check.status() == PolicyCheckStatus.VIOLATED);
        return new PolicySafetyEvaluation(eligible, checks, violations);
    }

    private PolicyCheck evaluateRule(
            PolicyRule rule, DependencyGraph graph, ScenarioDefinition scenario,
            ProjectionResult projection) {
        return switch (rule.type()) {
            case ALLOWED_ACTION_TYPES -> allowedActions(rule, scenario);
            case ALLOWED_SCENARIO_IDS -> allowedScenarios(rule, scenario);
            case TARGETS_APPROVED -> approvedTargets(rule, graph, projection);
            case TARGET_BOUNDARIES -> targetBoundaries(rule, graph, projection);
            case NO_PROHIBITED_CROSS_BOUNDARY -> crossBoundary(rule, graph);
            case APPROVED_LOCAL_ARTIFACTS -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.ARTIFACT_REGISTRY
                            || node.type() == NodeType.PACKAGE_FEED,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL && node.isApproved(),
                    "approved local artifact sources", true);
            case AUTHORIZED_LOCAL_OPERATOR -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.OPERATOR,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL && node.isApproved(),
                    "an authorized local operator", false);
            case LOCAL_IDENTITY -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.IDENTITY,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL,
                    "a local identity provider", false);
            case SECRETS_KEYS_AVAILABLE -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.SECRET_KEY,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL,
                    "a local secrets/key service", false);
            case BACKUP_AVAILABLE -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.BACKUP,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL,
                    "a local backup", false);
            case LOCAL_TELEMETRY -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.MONITORING,
                    node -> node.boundaryLocation() == BoundaryLocation.INTERNAL,
                    "local telemetry", false);
            case SIGNED_ARTIFACTS -> nodeCheck(rule, graph, projection,
                    node -> node.type() == NodeType.ARTIFACT_REGISTRY
                            || node.type() == NodeType.PACKAGE_FEED,
                    node -> node.capabilities().contains("signed-artifacts"),
                    "signed artifact sources", true);
            case CUSTOM_METADATA -> customMetadata(rule, graph, projection);
            default -> check(rule, PolicyCheckStatus.NOT_APPLICABLE,
                    "Extension rule is not implemented by this module", List.of());
        };
    }

    private PolicyCheck allowedActions(PolicyRule rule, ScenarioDefinition scenario) {
        Set<String> allowed = strings(rule.parameters().get("allowedActionTypes"));
        List<String> disallowed = scenario.actions().stream()
                .map(action -> action.type().name())
                .filter(type -> !allowed.contains(type))
                .distinct().toList();
        return check(rule, disallowed.isEmpty() ? PolicyCheckStatus.SATISFIED
                        : PolicyCheckStatus.VIOLATED,
                disallowed.isEmpty() ? "All action types are allowlisted"
                        : "Disallowed action types: " + String.join(", ", disallowed),
                disallowed);
    }

    private PolicyCheck allowedScenarios(PolicyRule rule, ScenarioDefinition scenario) {
        Set<String> allowed = strings(rule.parameters().get("allowedScenarioIds"));
        boolean permitted = allowed.contains(scenario.id());
        return check(rule, permitted ? PolicyCheckStatus.SATISFIED : PolicyCheckStatus.VIOLATED,
                permitted ? "Scenario ID is allowlisted"
                        : "Scenario ID is not allowlisted: " + scenario.id(),
                List.of(scenario.id()));
    }

    private PolicyCheck approvedTargets(
            PolicyRule rule, DependencyGraph graph, ProjectionResult projection) {
        Map<String, GraphNode> nodes = graph.nodes().stream()
                .collect(Collectors.toMap(GraphNode::id, node -> node));
        Set<String> selected = projection.appliedActions().stream()
                .flatMap(action -> action.selectedNodeIds().stream()).collect(Collectors.toSet());
        if (selected.isEmpty()) {
            return check(rule, PolicyCheckStatus.NOT_APPLICABLE,
                    "Scenario does not directly target nodes", List.of());
        }
        List<String> unapproved = selected.stream()
                .filter(id -> nodes.containsKey(id) && !nodes.get(id).isApproved())
                .sorted().toList();
        return check(rule, unapproved.isEmpty() ? PolicyCheckStatus.SATISFIED
                        : PolicyCheckStatus.VIOLATED,
                unapproved.isEmpty() ? "All directly targeted nodes are approved"
                        : "Unapproved targeted nodes: " + String.join(", ", unapproved),
                unapproved);
    }

    private PolicyCheck targetBoundaries(
            PolicyRule rule, DependencyGraph graph, ProjectionResult projection) {
        Set<String> allowed = strings(rule.parameters().get("allowedBoundaries"));
        Map<String, GraphNode> nodes = graph.nodes().stream()
                .collect(Collectors.toMap(GraphNode::id, node -> node));
        Set<String> selected = projection.appliedActions().stream()
                .flatMap(action -> action.selectedNodeIds().stream()).collect(Collectors.toSet());
        if (selected.isEmpty()) {
            return check(rule, PolicyCheckStatus.NOT_APPLICABLE,
                    "Scenario does not directly target nodes", List.of());
        }
        List<String> outside = selected.stream()
                .filter(nodes::containsKey)
                .filter(id -> !allowed.contains(nodes.get(id).boundaryLocation().name()))
                .sorted().toList();
        return check(rule, outside.isEmpty() ? PolicyCheckStatus.SATISFIED
                        : PolicyCheckStatus.VIOLATED,
                outside.isEmpty() ? "All directly targeted nodes are in allowed boundaries"
                        : "Targets outside allowed boundaries: " + String.join(", ", outside),
                outside);
    }

    private PolicyCheck crossBoundary(PolicyRule rule, DependencyGraph graph) {
        List<String> offenders = graph.edges().stream().filter(GraphEdge::crossesBoundary)
                .map(GraphEdge::id).sorted().toList();
        return check(rule, offenders.isEmpty() ? PolicyCheckStatus.SATISFIED
                        : PolicyCheckStatus.VIOLATED,
                offenders.isEmpty() ? "No cross-boundary dependencies are modeled"
                        : "Cross-boundary dependencies: " + String.join(", ", offenders),
                offenders);
    }

    private PolicyCheck nodeCheck(
            PolicyRule rule, DependencyGraph graph, ProjectionResult projection,
            Predicate<GraphNode> relevant, Predicate<GraphNode> compliant,
            String expectation, boolean requireAll) {
        List<GraphNode> candidates = graph.nodes().stream().filter(relevant).toList();
        if (candidates.isEmpty()) {
            return check(rule, PolicyCheckStatus.NOT_APPLICABLE,
                    "No nodes exist for " + expectation, List.of());
        }
        List<String> acceptable = candidates.stream().filter(compliant)
                .filter(node -> !projection.unavailableNodeIds().contains(node.id()))
                .map(GraphNode::id).sorted().toList();
        boolean satisfied = requireAll
                ? acceptable.size() == candidates.size() : !acceptable.isEmpty();
        return check(rule, satisfied ? PolicyCheckStatus.SATISFIED : PolicyCheckStatus.VIOLATED,
                satisfied ? "Disruption retains " + expectation + ": " + String.join(", ", acceptable)
                        : "Disruption leaves no compliant " + expectation,
                candidates.stream().map(GraphNode::id).sorted().toList());
    }

    private PolicyCheck customMetadata(
            PolicyRule rule, DependencyGraph graph, ProjectionResult projection) {
        String key = String.valueOf(rule.parameters().get("metadataKey"));
        String expected = String.valueOf(rule.parameters().get("expectedValue"));
        List<String> matching = graph.nodes().stream()
                .filter(node -> expected.equals(node.metadata().get(key)))
                .filter(node -> !projection.unavailableNodeIds().contains(node.id()))
                .map(GraphNode::id).sorted().toList();
        return check(rule, matching.isEmpty() ? PolicyCheckStatus.VIOLATED
                        : PolicyCheckStatus.SATISFIED,
                matching.isEmpty() ? "No available node satisfies " + key + "=" + expected
                        : "Metadata condition is satisfied by " + String.join(", ", matching),
                matching);
    }

    private static PolicyCheck check(
            PolicyRule rule, PolicyCheckStatus status, String explanation, List<String> related) {
        return new PolicyCheck(rule.id(), rule.type(), status, rule.isExecutionConstraint(),
                explanation, related);
    }

    private static Set<String> strings(Object value) {
        if (!(value instanceof List<?> list)) return Set.of();
        return list.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet());
    }
}
