package io.github.sovereignrescue.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
public final class Domain {
    private Domain() {}

    public enum NodeType {
        SERVICE, COMPUTE, DATASTORE, IDENTITY, OPERATOR, ARTIFACT_REGISTRY, PACKAGE_FEED,
        SECRET_KEY, BACKUP, MONITORING, DNS_NETWORK, CERTIFICATE, EXTERNAL_API, CUSTOM
    }

    public enum BoundaryLocation { INTERNAL, EXTERNAL }
    public enum Criticality { LOW, MEDIUM, HIGH, CRITICAL }
    public enum RecoveryPhase { RUN, OBSERVE, REBUILD, RECOVER, PATCH }
    public enum RelationshipType {
        DEPENDS_ON, AUTHENTICATES_WITH, OPERATED_BY, FETCHES_ARTIFACT_FROM, FETCHES_PACKAGE_FROM,
        READS_SECRET_FROM, RESTORES_FROM, MONITORED_BY, RESOLVES_THROUGH, CONNECTS_TO,
        SECURED_BY, FAILS_OVER_TO, CUSTOM
    }
    public enum ActionType {
        NODE_OUTAGE, EDGE_OUTAGE, EXTERNAL_NETWORK_LOSS, OPERATOR_UNAVAILABLE,
        IDENTITY_UNAVAILABLE, REGISTRY_UNAVAILABLE, PACKAGE_FEED_UNAVAILABLE,
        MONITORING_UNAVAILABLE, REGION_UNAVAILABLE, ZONE_UNAVAILABLE, LATENCY_DEGRADATION,
        KUBERNETES_POD_DELETE, KUBERNETES_DEPLOYMENT_SCALE_ZERO,
        KUBERNETES_NETWORK_POLICY_ISOLATE, KUBERNETES_DNS_EGRESS_POLICY_REMOVE, CUSTOM
    }
    public enum SafetyClassification { LOGICAL_ONLY, DRY_RUN_SAFE, LIVE_GUARDED }
    public enum OperationalStatus { SUCCESS, FAILED, UNSUPPORTED }
    public enum PolicyCheckStatus { SATISFIED, VIOLATED, NOT_APPLICABLE }
    public enum AuditEventType {
        PREFLIGHT_STARTED, PREFLIGHT_PASSED, ACTION_PLANNED, ACTION_EXECUTED, VERIFIED,
        ROLLBACK_STARTED, ROLLBACK_COMPLETED, RECOVERY_VERIFIED, REJECTED
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record AdapterBinding(String adapterType, String resourceId, Map<String, String> configuration) {
        public AdapterBinding {
            configuration = immutableMap(configuration);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record GraphNode(
            String id, String name, NodeType type, BoundaryLocation boundaryLocation,
            Criticality criticality, Boolean approved, Set<String> capabilities,
            Map<String, String> metadata, AdapterBinding adapterBinding) {
        public GraphNode {
            capabilities = immutableSet(capabilities);
            metadata = immutableMap(metadata);
        }

        public boolean isApproved() { return Boolean.TRUE.equals(approved); }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record GraphEdge(
            String id, String from, String to, RelationshipType relationshipType,
            Set<RecoveryPhase> criticalPhases, Boolean boundaryCrossing, Boolean required,
            String fallbackNodeId, Map<String, String> metadata) {
        public GraphEdge {
            criticalPhases = immutableSet(criticalPhases);
            metadata = immutableMap(metadata);
        }

        public boolean isRequired() { return !Boolean.FALSE.equals(required); }
        public boolean crossesBoundary() { return Boolean.TRUE.equals(boundaryCrossing); }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record DependencyGraph(String schemaVersion, List<GraphNode> nodes, List<GraphEdge> edges) {
        public DependencyGraph {
            nodes = immutableList(nodes);
            edges = immutableList(edges);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record PolicyRule(
            String id, String type, Boolean enabled, Boolean executionConstraint,
            Map<String, Object> parameters) {
        public PolicyRule {
            parameters = immutableMap(parameters);
        }

        public boolean isEnabled() { return !Boolean.FALSE.equals(enabled); }
        public boolean isExecutionConstraint() { return Boolean.TRUE.equals(executionConstraint); }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record SovereignPolicy(
            String schemaVersion, String id, String name, BoundaryLocation sovereignBoundary,
            List<PolicyRule> rules, Map<String, String> metadata) {
        public SovereignPolicy {
            rules = immutableList(rules);
            metadata = immutableMap(metadata);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record ScopeSelector(
            Set<String> nodeIds, Set<NodeType> nodeTypes, Set<String> edgeIds,
            Set<BoundaryLocation> boundaryLocations, String capability,
            Map<String, String> metadataMatches) {
        public ScopeSelector {
            nodeIds = immutableSet(nodeIds);
            nodeTypes = immutableSet(nodeTypes);
            edgeIds = immutableSet(edgeIds);
            boundaryLocations = immutableSet(boundaryLocations);
            metadataMatches = immutableMap(metadataMatches);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record ScenarioAction(
            String id, ActionType type, ScopeSelector scope, Map<String, Object> parameters) {
        public ScenarioAction {
            parameters = immutableMap(parameters);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record ScenarioDefinition(
            String schemaVersion, String id, String name, String description,
            List<String> preconditions, List<ScenarioAction> actions, String duration,
            List<String> successCriteria, Map<String, String> cleanupMetadata,
            SafetyClassification safetyClassification) {
        public ScenarioDefinition {
            preconditions = immutableList(preconditions);
            actions = immutableList(actions);
            successCriteria = immutableList(successCriteria);
            cleanupMetadata = immutableMap(cleanupMetadata);
        }

        public Duration parsedDuration() {
            return duration == null || duration.isBlank() ? Duration.ZERO : Duration.parse(duration);
        }
    }

    public record ValidationError(String path, String code, String message) {}

    public record BrokenDependency(
            String edgeId, String fromNodeId, String toNodeId, RecoveryPhase phase,
            boolean fallbackUsed, String fallbackNodeId, String reason) {}

    public record FailureChain(
            RecoveryPhase phase, List<String> nodePath, String summary, String rootCauseNodeId) {
        public FailureChain { nodePath = immutableList(nodePath); }
    }

    public record PhaseImpact(
            RecoveryPhase phase, Set<String> affectedNodeIds, List<BrokenDependency> brokenDependencies,
            List<FailureChain> failureChains) {
        public PhaseImpact {
            affectedNodeIds = immutableSet(affectedNodeIds);
            brokenDependencies = immutableList(brokenDependencies);
            failureChains = immutableList(failureChains);
        }
    }

    public record AppliedAction(
            String actionId, ActionType actionType, Set<String> selectedNodeIds,
            Set<String> selectedEdgeIds, String description) {
        public AppliedAction {
            selectedNodeIds = immutableSet(selectedNodeIds);
            selectedEdgeIds = immutableSet(selectedEdgeIds);
        }
    }

    public record ProjectionResult(
            String scenarioId, Set<String> unavailableNodeIds, Set<String> degradedNodeIds,
            Set<String> unavailableEdgeIds, Map<RecoveryPhase, PhaseImpact> phaseImpacts,
            List<AppliedAction> appliedActions) {
        public ProjectionResult {
            unavailableNodeIds = immutableSet(unavailableNodeIds);
            degradedNodeIds = immutableSet(degradedNodeIds);
            unavailableEdgeIds = immutableSet(unavailableEdgeIds);
            phaseImpacts = immutableMap(phaseImpacts);
            appliedActions = immutableList(appliedActions);
        }
    }

    public record PolicyCheck(
            String checkId, String checkType, PolicyCheckStatus status, boolean executionConstraint,
            String explanation, List<String> relatedIds) {
        public PolicyCheck { relatedIds = immutableList(relatedIds); }
    }

    public record PolicySafetyEvaluation(
            boolean eligible, List<PolicyCheck> checks, List<String> violations) {
        public PolicySafetyEvaluation {
            checks = immutableList(checks);
            violations = immutableList(violations);
        }
    }

    public record ScenarioApplicability(
            boolean applicable, List<String> reasons, Set<String> selectedNodeIds,
            Set<String> selectedEdgeIds) {
        public ScenarioApplicability {
            reasons = immutableList(reasons);
            selectedNodeIds = immutableSet(selectedNodeIds);
            selectedEdgeIds = immutableSet(selectedEdgeIds);
        }
    }

    public record CleanupSummary(
            Map<String, String> declaredCleanup, boolean rollbackRequired,
            boolean rollbackPerformed, String result) {
        public CleanupSummary { declaredCleanup = immutableMap(declaredCleanup); }
    }

    public record ImpactSummary(
            Set<String> directNodeIds, Set<String> directEdgeIds,
            Set<String> transitiveNodeIds, Set<String> affectedServiceIds,
            Set<String> fallbackEdgeIds) {
        public ImpactSummary {
            directNodeIds = immutableSet(directNodeIds);
            directEdgeIds = immutableSet(directEdgeIds);
            transitiveNodeIds = immutableSet(transitiveNodeIds);
            affectedServiceIds = immutableSet(affectedServiceIds);
            fallbackEdgeIds = immutableSet(fallbackEdgeIds);
        }
    }

    public record AuditEvent(
            Instant timestamp, String runId, AuditEventType type, String actionId,
            String adapter, OperationalStatus status, String resource,
            String message, Map<String, String> details) {
        public AuditEvent {
            details = immutableMap(details);
        }
    }

    public record DisruptionResult(
            String schemaVersion, String runId, Instant generatedAt, String graphSchemaVersion,
            String policyId, String scenarioId, ScenarioApplicability applicability,
            ProjectionResult projection, ImpactSummary impactSummary,
            PolicySafetyEvaluation policySafety,
            CleanupSummary cleanup, List<AuditEvent> auditEvents) {
        public DisruptionResult {
            auditEvents = immutableList(auditEvents);
        }
    }

    private static <T> List<T> immutableList(List<T> value) {
        return value == null ? List.of() : List.copyOf(value);
    }

    private static <T> Set<T> immutableSet(Set<T> value) {
        return value == null ? Set.of() : Set.copyOf(value);
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> value) {
        return value == null ? Map.of() : Map.copyOf(value);
    }
}
