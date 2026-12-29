package io.github.sovereignrescue;

import io.github.sovereignrescue.execution.*;
import io.github.sovereignrescue.execution.KubernetesClientFacade.DeploymentState;
import io.github.sovereignrescue.execution.KubernetesClientFacade.PodState;
import io.github.sovereignrescue.execution.SafeScenarioExecutor.ExecutionOutcome;
import io.github.sovereignrescue.io.DocumentMapper;
import io.github.sovereignrescue.model.Domain.*;
import io.github.sovereignrescue.validation.InputValidator;
import io.kubernetes.client.openapi.models.V1LabelSelector;
import io.kubernetes.client.openapi.models.V1NetworkPolicy;
import io.kubernetes.client.openapi.models.V1NetworkPolicySpec;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class KubernetesScenarioActionAdapterTest {
    private final DocumentMapper mapper = new DocumentMapper();

    @Test
    void liveSamplesAreValidGuardedAndNotPartOfLogicalCatalog() throws Exception {
        DependencyGraph graph = graph();
        InputValidator validator = new InputValidator();
        try (var files = Files.list(Path.of("samples", "live-scenarios"))) {
            for (Path file : files.toList()) {
                ScenarioDefinition scenario = mapper.read(file, ScenarioDefinition.class);
                assertEquals(SafetyClassification.LIVE_GUARDED, scenario.safetyClassification());
                assertTrue(validator.validate(scenario, graph).isEmpty(), file.toString());
            }
        }
    }

    @Test
    void dryRunPlansBoundResourceWithoutMutation() throws Exception {
        FakeClient client = readyClient();
        KubernetesScenarioActionAdapter adapter =
                new KubernetesScenarioActionAdapter(graph(), client);

        ExecutionOutcome outcome = new SafeScenarioExecutor().run(
                scenario("deployment-scale-zero.yaml"), adapter, context(true, "LIVE_GUARDED"));

        assertTrue(outcome.success());
        assertEquals(2, client.replicas);
        assertTrue(client.writes.isEmpty());
        assertTrue(outcome.auditEvents().stream()
                .anyMatch(event -> event.type() == AuditEventType.ACTION_PLANNED));
        assertTrue(outcome.auditEvents().stream()
                .noneMatch(event -> event.type() == AuditEventType.ACTION_EXECUTED));
    }

    @Test
    void deploymentImpactIsVerifiedThenReplicasAreRestoredAndVerified() throws Exception {
        FakeClient client = readyClient();
        ExecutionOutcome outcome = execute(
                scenario("deployment-scale-zero.yaml"), client);

        assertTrue(outcome.success());
        assertTrue(outcome.rollbackPerformed());
        assertTrue(outcome.recoveryVerified());
        assertEquals(2, client.replicas);
        assertEquals(List.of("deployment:0", "deployment:2"), client.writes);
        assertEventOrder(outcome, AuditEventType.ACTION_EXECUTED, AuditEventType.VERIFIED,
                AuditEventType.ROLLBACK_STARTED, AuditEventType.RECOVERY_VERIFIED);
    }

    @Test
    void namedPoliciesAreRemovedRestoredAndRollbackIsIdempotent() throws Exception {
        for (String scenarioName : List.of(
                "dependency-isolation.yaml", "dns-egress-policy-removal.yaml")) {
            FakeClient client = readyClient();
            ScenarioDefinition scenario = scenario(scenarioName);
            KubernetesScenarioActionAdapter adapter =
                    new KubernetesScenarioActionAdapter(graph(), client);

            ExecutionOutcome outcome =
                    new SafeScenarioExecutor().run(scenario, adapter, context(false, "LIVE_GUARDED"));
            assertTrue(outcome.success(), scenarioName);
            assertTrue(outcome.recoveryVerified());
            assertTrue(client.policies.containsKey(policyName(scenarioName)));
            assertEquals(List.of("policy:delete:" + policyName(scenarioName),
                    "policy:create:" + policyName(scenarioName)), client.writes);

            ScenarioAction action = scenario.actions().getFirst();
            assertTrue(adapter.rollback(action, context(false, "LIVE_GUARDED")).success());
            assertEquals(2, client.writes.size(), "second rollback must not mutate");
        }
    }

    @Test
    void onePodIsDeletedAndControllerReplacementIsVerified() throws Exception {
        FakeClient client = readyClient();
        ExecutionOutcome outcome = execute(
                scenario("pod-controller-replacement.yaml"), client);

        assertTrue(outcome.success());
        assertTrue(outcome.recoveryVerified());
        assertEquals(List.of("pod:delete:orders-7d9f6b5c4-x2abc"), client.writes);
        assertTrue(client.replacementReady);
    }

    @Test
    void strictMappingRejectsUnboundWrongClusterClusterScopedProdAndSelectors() throws Exception {
        DependencyGraph source = graph();
        ScenarioDefinition deployment = scenario("deployment-scale-zero.yaml");
        GraphNode valid = node(source, "recovery-orders-deployment");
        List<GraphNode> invalidNodes = List.of(
                withBinding(valid, null),
                withConfig(valid, "clusterResourceId",
                        KubernetesScenarioActionAdapter.CLUSTER_RESOURCE_ID
                                .replace("aks-sr-recovery", "aks-sr-original")),
                withConfig(valid, "namespace", "original"),
                withConfig(valid, "resourceKind", "Namespace"),
                withResourceId(valid, "prod-orders"));

        for (GraphNode invalid : invalidNodes) {
            KubernetesScenarioActionAdapter adapter = new KubernetesScenarioActionAdapter(
                    replaceNode(source, invalid), readyClient());
            ScenarioActionAdapter.AdapterResult result =
                    adapter.preflight(deployment.actions().getFirst(), context(true, null));
            assertEquals(OperationalStatus.UNSUPPORTED, result.status(), invalid.toString());
        }

        ScenarioAction selected = new ScenarioAction("selector",
                ActionType.KUBERNETES_DEPLOYMENT_SCALE_ZERO,
                new ScopeSelector(Set.of("recovery-orders-deployment"),
                        Set.of(NodeType.COMPUTE), Set.of(), Set.of(), null, Map.of()), Map.of());
        KubernetesScenarioActionAdapter adapter =
                new KubernetesScenarioActionAdapter(source, readyClient());
        assertEquals(OperationalStatus.UNSUPPORTED,
                adapter.preflight(selected, context(true, null)).status());
    }

    @Test
    void preflightRejectsNamespaceWhoseIdentityLabelsDoNotMatch() throws Exception {
        FakeClient client = readyClient();
        client.namespaceLabels = Map.of(
                "sovereignrescue.io/environment", "original",
                "sovereignrescue.io/subscription-id",
                KubernetesScenarioActionAdapter.SUBSCRIPTION_ID,
                "sovereignrescue.io/cluster-name", "aks-sr-original");
        KubernetesScenarioActionAdapter adapter =
                new KubernetesScenarioActionAdapter(graph(), client);

        ScenarioActionAdapter.AdapterResult result = adapter.preflight(
                scenario("deployment-scale-zero.yaml").actions().getFirst(),
                context(true, null));

        assertEquals(OperationalStatus.UNSUPPORTED, result.status());
        assertTrue(client.writes.isEmpty());
    }

    @Test
    void unmappedAndParameterizedActionsReturnStructuredUnsupported() throws Exception {
        KubernetesScenarioActionAdapter adapter =
                new KubernetesScenarioActionAdapter(graph(), readyClient());
        ScenarioAction latency = new ScenarioAction("latency", ActionType.LATENCY_DEGRADATION,
                new ScopeSelector(Set.of("recovery-orders-deployment"),
                        Set.of(), Set.of(), Set.of(), null, Map.of()), Map.of("latencyMs", 5));
        assertFalse(adapter.supports(latency));

        ScenarioAction parameterized = new ScenarioAction("command",
                ActionType.KUBERNETES_DEPLOYMENT_SCALE_ZERO, latency.scope(),
                Map.of("command", "anything"));
        ScenarioActionAdapter.AdapterResult result =
                adapter.preflight(parameterized, context(true, null));
        assertEquals(OperationalStatus.UNSUPPORTED, result.status());
        assertEquals("map-action", result.operation());
    }

    @Test
    void liveExecutionRequiresGuardedClassificationExactAllowlistAndApproval() throws Exception {
        FakeClient client = readyClient();
        KubernetesScenarioActionAdapter adapter =
                new KubernetesScenarioActionAdapter(graph(), client);
        ScenarioDefinition live = scenario("deployment-scale-zero.yaml");
        ScenarioDefinition logical = new ScenarioDefinition(
                live.schemaVersion(), live.id(), live.name(), live.description(),
                live.preconditions(), live.actions(), live.duration(), live.successCriteria(),
                live.cleanupMetadata(), SafetyClassification.LOGICAL_ONLY);

        assertFalse(new SafeScenarioExecutor().run(
                logical, adapter, context(false, "LIVE_GUARDED")).success());
        assertFalse(new SafeScenarioExecutor().run(
                live, adapter, context(false, null)).success());
        assertFalse(new SafeScenarioExecutor().run(
                live, adapter, new ScenarioActionAdapter.ExecutionContext(
                        "run", "original", false, "LIVE_GUARDED",
                        Set.of(KubernetesScenarioActionAdapter.ENVIRONMENT),
                        OPERATION_BUDGET, Map.of())).success());
        assertTrue(client.writes.isEmpty());
    }

    @Test
    void failureAfterMutationAlwaysRollsBackAndVerifiesRecovery() throws Exception {
        FakeClient client = readyClient();
        client.failAfterScaleToZero = true;

        ExecutionOutcome outcome = execute(
                scenario("deployment-scale-zero.yaml"), client);

        assertFalse(outcome.success());
        assertTrue(outcome.rollbackPerformed());
        assertTrue(outcome.recoveryVerified());
        assertEquals(2, client.replicas);
        assertEquals(List.of("deployment:0", "deployment:2"), client.writes);
    }

    @Test
    void timeoutAfterMutationTriggersRollbackAndRecoveryVerification() throws Exception {
        ScenarioDefinition scenario = scenario("deployment-scale-zero.yaml");
        TimeoutAdapter adapter = new TimeoutAdapter();
        ScenarioActionAdapter.ExecutionContext context = new ScenarioActionAdapter.ExecutionContext(
                "run", KubernetesScenarioActionAdapter.ENVIRONMENT, false, "LIVE_GUARDED",
                Set.of(KubernetesScenarioActionAdapter.ENVIRONMENT),
                Duration.ofMillis(25), Map.of());

        ExecutionOutcome outcome = new SafeScenarioExecutor().run(scenario, adapter, context);

        assertFalse(outcome.success());
        assertTrue(outcome.rollbackPerformed());
        assertTrue(outcome.recoveryVerified());
        assertFalse(adapter.mutated);
        assertTrue(outcome.auditEvents().stream().anyMatch(event ->
                event.type() == AuditEventType.REJECTED
                        && event.message().contains("timed out")));
    }

    @Test
    void operationalResultsRedactSecrets() {
        ScenarioActionAdapter.AdapterResult result = new ScenarioActionAdapter.AdapterResult(
                OperationalStatus.FAILED, "test", "resource",
                "authorization=abc bearer xyz", Map.of("approvalToken", "abc", "safe", "ok"));

        assertFalse(result.message().contains("abc"));
        assertFalse(result.message().contains("xyz"));
        assertEquals("[REDACTED]", result.details().get("approvalToken"));
        assertEquals("ok", result.details().get("safe"));
    }

    private ExecutionOutcome execute(ScenarioDefinition scenario, FakeClient client)
            throws Exception {
        return new SafeScenarioExecutor().run(scenario,
                new KubernetesScenarioActionAdapter(graph(), client),
                context(false, "LIVE_GUARDED"));
    }

    private static void assertEventOrder(ExecutionOutcome outcome, AuditEventType... types) {
        int previous = -1;
        for (AuditEventType type : types) {
            int index = -1;
            for (int i = 0; i < outcome.auditEvents().size(); i++) {
                if (outcome.auditEvents().get(i).type() == type) {
                    index = i;
                    break;
                }
            }
            assertTrue(index > previous, type.toString());
            previous = index;
        }
    }

    /**
     * Generous on purpose. {@code SafeScenarioExecutor} runs every adapter call on a fresh
     * virtual-thread executor, and the first such call in a JVM pays a one-off warm-up cost
     * that can exceed 100ms on a loaded or containerised machine -- which made whichever test
     * happened to run first fail. Timeout behaviour itself is covered by
     * {@link #timeoutAfterMutationTriggersRollbackAndRecoveryVerification()}, which pins its
     * own 25ms budget against a deliberately blocking adapter, so widening the shared happy-path
     * budget here removes the flake without weakening that assertion.
     */
    private static final Duration OPERATION_BUDGET = Duration.ofSeconds(10);

    private ScenarioActionAdapter.ExecutionContext context(boolean dryRun, String approval) {
        return new ScenarioActionAdapter.ExecutionContext(
                "run", KubernetesScenarioActionAdapter.ENVIRONMENT, dryRun, approval,
                Set.of(KubernetesScenarioActionAdapter.ENVIRONMENT),
                OPERATION_BUDGET, Map.of());
    }

    private FakeClient readyClient() {
        FakeClient client = new FakeClient();
        client.policies.put("allow-orders-dependencies", policy("allow-orders-dependencies"));
        client.policies.put("allow-orders-dns-egress", policy("allow-orders-dns-egress"));
        return client;
    }

    private static V1NetworkPolicy policy(String name) {
        return new V1NetworkPolicy()
                .metadata(new V1ObjectMeta().name(name).namespace(
                        KubernetesScenarioActionAdapter.NAMESPACE).uid("uid-" + name))
                .spec(new V1NetworkPolicySpec().podSelector(new V1LabelSelector()));
    }

    private DependencyGraph graph() throws Exception {
        return mapper.read(Path.of("samples", "graphs", "orders-remediated.yaml"),
                DependencyGraph.class);
    }

    private ScenarioDefinition scenario(String name) throws Exception {
        return mapper.read(Path.of("samples", "live-scenarios", name),
                ScenarioDefinition.class);
    }

    private static String policyName(String scenario) {
        return scenario.startsWith("dependency")
                ? "allow-orders-dependencies" : "allow-orders-dns-egress";
    }

    private static GraphNode node(DependencyGraph graph, String id) {
        return graph.nodes().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
    }

    private static DependencyGraph replaceNode(DependencyGraph graph, GraphNode replacement) {
        List<GraphNode> nodes = graph.nodes().stream()
                .map(node -> node.id().equals(replacement.id()) ? replacement : node).toList();
        return new DependencyGraph(graph.schemaVersion(), nodes, graph.edges());
    }

    private static GraphNode withBinding(GraphNode node, AdapterBinding binding) {
        return new GraphNode(node.id(), node.name(), node.type(), node.boundaryLocation(),
                node.criticality(), node.approved(), node.capabilities(), node.metadata(), binding);
    }

    private static GraphNode withConfig(GraphNode node, String key, String value) {
        Map<String, String> config = new LinkedHashMap<>(node.adapterBinding().configuration());
        config.put(key, value);
        return withBinding(node, new AdapterBinding(
                node.adapterBinding().adapterType(), node.adapterBinding().resourceId(), config));
    }

    private static GraphNode withResourceId(GraphNode node, String resourceId) {
        return withBinding(node, new AdapterBinding(
                node.adapterBinding().adapterType(), resourceId,
                node.adapterBinding().configuration()));
    }

    private static final class FakeClient implements KubernetesClientFacade {
        private int replicas = 2;
        private boolean replacementReady;
        private boolean failAfterScaleToZero;
        private Map<String, String> namespaceLabels = Map.of(
                "sovereignrescue.io/environment", "recovery",
                "sovereignrescue.io/subscription-id",
                KubernetesScenarioActionAdapter.SUBSCRIPTION_ID,
                "sovereignrescue.io/cluster-name", "aks-sr-recovery");
        private final Map<String, V1NetworkPolicy> policies = new HashMap<>();
        private final List<String> writes = new ArrayList<>();

        @Override
        public Map<String, String> readTargetIdentityLabels(String namespace) {
            return namespaceLabels;
        }

        @Override
        public PodState readPod(String namespace, String name) {
            return new PodState(name, "pod-old", "ReplicaSet", "orders-7d9f6b5c4",
                    "controller-uid", true);
        }

        @Override
        public void deletePod(String namespace, String name, String uid) {
            writes.add("pod:delete:" + name);
            replacementReady = true;
        }

        @Override
        public Optional<PodState> findReadyReplacement(
                String namespace, String deletedUid, String controllerUid) {
            return replacementReady
                    ? Optional.of(new PodState("orders-new", "pod-new", "ReplicaSet",
                    "orders-7d9f6b5c4", controllerUid, true))
                    : Optional.empty();
        }

        @Override
        public DeploymentState readDeployment(String namespace, String name) {
            return new DeploymentState(name, replicas, "version-" + replicas);
        }

        @Override
        public void setDeploymentReplicas(
                String namespace, String name, int replicas, String expectedResourceVersion) {
            if (!("version-" + this.replicas).equals(expectedResourceVersion)) {
                throw new IllegalStateException("stale version");
            }
            this.replicas = replicas;
            writes.add("deployment:" + replicas);
            if (replicas == 0 && failAfterScaleToZero) {
                failAfterScaleToZero = false;
                throw new IllegalStateException("injected");
            }
        }

        @Override
        public Optional<V1NetworkPolicy> readNetworkPolicy(String namespace, String name) {
            return Optional.ofNullable(policies.get(name));
        }

        @Override
        public void deleteNetworkPolicy(String namespace, String name, String uid) {
            policies.remove(name);
            writes.add("policy:delete:" + name);
        }

        @Override
        public void createNetworkPolicy(String namespace, V1NetworkPolicy policy) {
            String name = policy.getMetadata().getName();
            policies.put(name, policy);
            writes.add("policy:create:" + name);
        }
    }

    private static final class TimeoutAdapter implements ScenarioActionAdapter {
        private volatile boolean mutated;

        @Override public String name() { return "timeout-test"; }
        @Override public boolean liveCapable() { return true; }
        @Override public boolean supports(ScenarioAction action) { return true; }
        @Override public AdapterResult preflight(ScenarioAction action, ExecutionContext context) {
            return AdapterResult.success("preflight", "test/resource", "ready");
        }
        @Override public AdapterResult execute(ScenarioAction action, ExecutionContext context) {
            mutated = true;
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return AdapterResult.success("execute", "test/resource", "late");
        }
        @Override public AdapterResult verify(ScenarioAction action, ExecutionContext context) {
            return AdapterResult.success("verify", "test/resource", "impact");
        }
        @Override public AdapterResult rollback(ScenarioAction action, ExecutionContext context) {
            mutated = false;
            return AdapterResult.success("rollback", "test/resource", "restored");
        }
        @Override public AdapterResult verifyRecovery(
                ScenarioAction action, ExecutionContext context) {
            return mutated ? AdapterResult.failure("not restored")
                    : AdapterResult.success("verify-recovery", "test/resource", "restored");
        }
    }
}
