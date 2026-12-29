package io.github.sovereignrescue.validation;

import io.github.sovereignrescue.model.Domain.*;

import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class InputValidator {
    private static final String GRAPH_VERSION = "1.0";
    private static final String POLICY_VERSION = "1.0";
    private static final String SCENARIO_VERSION = "1.0";

    public List<ValidationError> validate(DependencyGraph graph) {
        List<ValidationError> errors = new ArrayList<>();
        required(errors, graph.schemaVersion(), "schemaVersion");
        if (graph.schemaVersion() != null && !GRAPH_VERSION.equals(graph.schemaVersion())) {
            errors.add(error("schemaVersion", "UNSUPPORTED_VERSION", "Supported graph schema version is " + GRAPH_VERSION));
        }
        if (graph.nodes().isEmpty()) errors.add(error("nodes", "MISSING_NODES", "At least one node is required"));

        Set<String> nodeIds = new HashSet<>();
        for (int i = 0; i < graph.nodes().size(); i++) {
            GraphNode node = graph.nodes().get(i);
            String path = "nodes[" + i + "]";
            required(errors, node.id(), path + ".id");
            required(errors, node.name(), path + ".name");
            if (node.type() == null) errors.add(error(path + ".type", "REQUIRED", "Node type is required"));
            if (node.boundaryLocation() == null) errors.add(error(path + ".boundaryLocation", "REQUIRED", "Boundary location is required"));
            if (node.criticality() == null) errors.add(error(path + ".criticality", "REQUIRED", "Criticality is required"));
            if (node.approved() == null) errors.add(error(path + ".approved", "REQUIRED", "Approved status is required"));
            if (node.id() != null && !nodeIds.add(node.id())) {
                errors.add(error(path + ".id", "DUPLICATE_ID", "Duplicate node ID '" + node.id() + "'"));
            }
        }

        Set<String> edgeIds = new HashSet<>();
        for (int i = 0; i < graph.edges().size(); i++) {
            GraphEdge edge = graph.edges().get(i);
            String path = "edges[" + i + "]";
            required(errors, edge.id(), path + ".id");
            required(errors, edge.from(), path + ".from");
            required(errors, edge.to(), path + ".to");
            if (edge.relationshipType() == null) errors.add(error(path + ".relationshipType", "REQUIRED", "Relationship type is required"));
            if (edge.criticalPhases().isEmpty()) errors.add(error(path + ".criticalPhases", "REQUIRED", "At least one critical recovery phase is required"));
            if (edge.boundaryCrossing() == null) errors.add(error(path + ".boundaryCrossing", "REQUIRED", "Boundary crossing status is required"));
            if (edge.required() == null) errors.add(error(path + ".required", "REQUIRED", "Required/optional status is required"));
            if (edge.id() != null && !edgeIds.add(edge.id())) errors.add(error(path + ".id", "DUPLICATE_ID", "Duplicate edge ID '" + edge.id() + "'"));
            if (edge.from() != null && !nodeIds.contains(edge.from())) errors.add(error(path + ".from", "DANGLING_EDGE", "Unknown source node '" + edge.from() + "'"));
            if (edge.to() != null && !nodeIds.contains(edge.to())) errors.add(error(path + ".to", "DANGLING_EDGE", "Unknown target node '" + edge.to() + "'"));
            if (edge.fallbackNodeId() != null && !nodeIds.contains(edge.fallbackNodeId())) {
                errors.add(error(path + ".fallbackNodeId", "UNKNOWN_FALLBACK", "Unknown fallback node '" + edge.fallbackNodeId() + "'"));
            }
        }
        return List.copyOf(errors);
    }

    public List<ValidationError> validate(SovereignPolicy policy) {
        List<ValidationError> errors = new ArrayList<>();
        required(errors, policy.schemaVersion(), "schemaVersion");
        if (policy.schemaVersion() != null && !POLICY_VERSION.equals(policy.schemaVersion())) {
            errors.add(error("schemaVersion", "UNSUPPORTED_VERSION", "Supported policy schema version is " + POLICY_VERSION));
        }
        required(errors, policy.id(), "id");
        required(errors, policy.name(), "name");
        if (policy.sovereignBoundary() == null) errors.add(error("sovereignBoundary", "REQUIRED", "Sovereign boundary is required"));
        if (policy.rules().isEmpty()) errors.add(error("rules", "MISSING_RULES", "At least one policy rule is required"));
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < policy.rules().size(); i++) {
            PolicyRule rule = policy.rules().get(i);
            String path = "rules[" + i + "]";
            required(errors, rule.id(), path + ".id");
            required(errors, rule.type(), path + ".type");
            if (rule.enabled() == null) errors.add(error(path + ".enabled", "REQUIRED", "Enabled status is required"));
            if (rule.executionConstraint() == null) {
                errors.add(error(path + ".executionConstraint", "REQUIRED",
                        "Execution-constraint status is required"));
            }
            if (rule.id() != null && !ids.add(rule.id())) errors.add(error(path + ".id", "DUPLICATE_ID", "Duplicate rule ID '" + rule.id() + "'"));
            validatePolicyParameters(rule, path, errors);
        }
        return List.copyOf(errors);
    }

    public List<ValidationError> validate(ScenarioDefinition scenario, DependencyGraph graph) {
        List<ValidationError> errors = new ArrayList<>();
        required(errors, scenario.schemaVersion(), "schemaVersion");
        if (scenario.schemaVersion() != null && !SCENARIO_VERSION.equals(scenario.schemaVersion())) {
            errors.add(error("schemaVersion", "UNSUPPORTED_VERSION", "Supported scenario schema version is " + SCENARIO_VERSION));
        }
        required(errors, scenario.id(), "id");
        required(errors, scenario.name(), "name");
        required(errors, scenario.description(), "description");
        if (scenario.actions().isEmpty()) errors.add(error("actions", "MISSING_ACTIONS", "At least one scenario action is required"));
        if (scenario.preconditions().isEmpty()) errors.add(error("preconditions", "REQUIRED", "At least one precondition is required"));
        if (scenario.successCriteria().isEmpty()) errors.add(error("successCriteria", "REQUIRED", "At least one success criterion is required"));
        required(errors, scenario.duration(), "duration");
        if (scenario.safetyClassification() == null) errors.add(error("safetyClassification", "REQUIRED", "Safety classification is required"));
        try {
            if (scenario.duration() != null && !scenario.duration().isBlank()
                    && (scenario.parsedDuration().isZero() || scenario.parsedDuration().isNegative())) {
                errors.add(error("duration", "INVALID_DURATION", "Duration must be greater than zero"));
            }
        } catch (DateTimeException ex) {
            errors.add(error("duration", "INVALID_DURATION", "Duration must use ISO-8601 format, for example PT15M"));
        }
        Set<String> nodeIds = new HashSet<>();
        graph.nodes().forEach(node -> nodeIds.add(node.id()));
        Set<String> edgeIds = new HashSet<>();
        graph.edges().forEach(edge -> edgeIds.add(edge.id()));
        Set<String> actionIds = new HashSet<>();
        for (int i = 0; i < scenario.actions().size(); i++) {
            ScenarioAction action = scenario.actions().get(i);
            String path = "actions[" + i + "]";
            required(errors, action.id(), path + ".id");
            if (action.type() == null) errors.add(error(path + ".type", "REQUIRED", "Action type is required"));
            if (action.id() != null && !actionIds.add(action.id())) errors.add(error(path + ".id", "DUPLICATE_ID", "Duplicate action ID '" + action.id() + "'"));
            if (action.scope() == null) {
                errors.add(error(path + ".scope", "REQUIRED", "Action scope is required"));
                continue;
            }
            action.scope().nodeIds().stream().filter(id -> !nodeIds.contains(id)).forEach(id ->
                    errors.add(error(path + ".scope.nodeIds", "UNKNOWN_SCENARIO_REFERENCE", "Unknown node '" + id + "'")));
            action.scope().edgeIds().stream().filter(id -> !edgeIds.contains(id)).forEach(id ->
                    errors.add(error(path + ".scope.edgeIds", "UNKNOWN_SCENARIO_REFERENCE", "Unknown edge '" + id + "'")));
            if (action.type() == ActionType.REGION_UNAVAILABLE && !action.parameters().containsKey("region")) {
                errors.add(error(path + ".parameters.region", "REQUIRED", "Region outage requires a region parameter"));
            }
            if (action.type() == ActionType.ZONE_UNAVAILABLE && !action.parameters().containsKey("zone")) {
                errors.add(error(path + ".parameters.zone", "REQUIRED", "Zone outage requires a zone parameter"));
            }
            if (action.type() == ActionType.LATENCY_DEGRADATION
                    && !action.parameters().containsKey("latencyMs")
                    && !action.parameters().containsKey("errorRatePercent")) {
                errors.add(error(path + ".parameters", "REQUIRED",
                        "Latency degradation requires latencyMs or errorRatePercent"));
            }
            if (isKubernetesAction(action.type())) {
                if (scenario.safetyClassification() != SafetyClassification.LIVE_GUARDED) {
                    errors.add(error(path, "UNSAFE_CLASSIFICATION",
                            "Kubernetes actions require LIVE_GUARDED safety classification"));
                }
                if (!action.parameters().isEmpty()) {
                    errors.add(error(path + ".parameters", "UNSUPPORTED_PARAMETER",
                            "Kubernetes actions do not accept operation parameters"));
                }
                boolean explicitNodeOnly = action.scope().nodeIds().size() == 1
                        && action.scope().nodeTypes().isEmpty()
                        && action.scope().edgeIds().isEmpty()
                        && action.scope().boundaryLocations().isEmpty()
                        && action.scope().capability() == null
                        && action.scope().metadataMatches().isEmpty();
                if (!explicitNodeOnly) {
                    errors.add(error(path + ".scope", "UNSAFE_SELECTOR",
                            "Kubernetes actions require one explicit node ID and no selectors"));
                } else {
                    String nodeId = action.scope().nodeIds().iterator().next();
                    graph.nodes().stream().filter(node -> node.id().equals(nodeId))
                            .filter(node -> node.adapterBinding() == null)
                            .forEach(node -> errors.add(error(path + ".scope.nodeIds",
                                    "UNBOUND_RESOURCE",
                                    "Kubernetes target node must have an adapter binding")));
                }
            }
        }
        return List.copyOf(errors);
    }

    private static boolean isKubernetesAction(ActionType type) {
        return type == ActionType.KUBERNETES_POD_DELETE
                || type == ActionType.KUBERNETES_DEPLOYMENT_SCALE_ZERO
                || type == ActionType.KUBERNETES_NETWORK_POLICY_ISOLATE
                || type == ActionType.KUBERNETES_DNS_EGRESS_POLICY_REMOVE;
    }

    public void validateAll(DependencyGraph graph, SovereignPolicy policy, ScenarioDefinition scenario)
            throws ValidationException {
        List<ValidationError> errors = new ArrayList<>(validate(graph));
        errors.addAll(validate(policy));
        errors.addAll(validate(scenario, graph));
        if (!errors.isEmpty()) throw new ValidationException(errors);
    }

    private static void required(List<ValidationError> errors, String value, String path) {
        if (value == null || value.isBlank()) errors.add(error(path, "REQUIRED", "Value is required"));
    }

    private static ValidationError error(String path, String code, String message) {
        return new ValidationError(path, code, message);
    }

    private static void validatePolicyParameters(
            PolicyRule rule, String path, List<ValidationError> errors) {
        switch (rule.type() == null ? "" : rule.type()) {
            case "ALLOWED_ACTION_TYPES" -> requireList(
                    rule, "allowedActionTypes", path, errors, ActionType.class);
            case "ALLOWED_SCENARIO_IDS" -> requireList(
                    rule, "allowedScenarioIds", path, errors, null);
            case "TARGET_BOUNDARIES" -> requireList(
                    rule, "allowedBoundaries", path, errors, BoundaryLocation.class);
            case "CUSTOM_METADATA" -> {
                if (!rule.parameters().containsKey("metadataKey")
                        || !rule.parameters().containsKey("expectedValue")) {
                    errors.add(error(path + ".parameters", "MALFORMED_POLICY_RULE",
                            "CUSTOM_METADATA requires metadataKey and expectedValue"));
                }
            }
            default -> {
                // Parameter-free built-ins and extension rules are allowed.
            }
        }
    }

    private static void requireList(
            PolicyRule rule, String parameter, String path, List<ValidationError> errors,
            Class<? extends Enum<?>> enumType) {
        if (!(rule.parameters().get(parameter) instanceof List<?> list) || list.isEmpty()) {
            errors.add(error(path + ".parameters." + parameter, "MALFORMED_POLICY_RULE",
                    parameter + " must be a non-empty list"));
            return;
        }
        if (enumType != null) {
            Set<String> values = java.util.Arrays.stream(enumType.getEnumConstants())
                    .map(Enum::name).collect(java.util.stream.Collectors.toSet());
            list.stream().map(String::valueOf).filter(value -> !values.contains(value))
                    .forEach(value -> errors.add(error(path + ".parameters." + parameter,
                            "MALFORMED_POLICY_RULE",
                            "Unknown " + parameter + " value '" + value + "'")));
        }
    }
}
