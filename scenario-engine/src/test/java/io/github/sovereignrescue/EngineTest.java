package io.github.sovereignrescue;

import io.github.sovereignrescue.cli.SovereignRescueCli;
import io.github.sovereignrescue.engine.DisruptionService;
import io.github.sovereignrescue.engine.GraphProjectionEngine;
import io.github.sovereignrescue.execution.LogicalSimulationAdapter;
import io.github.sovereignrescue.execution.SafeScenarioExecutor;
import io.github.sovereignrescue.execution.ScenarioActionAdapter;
import io.github.sovereignrescue.io.DocumentMapper;
import io.github.sovereignrescue.model.Domain.*;
import io.github.sovereignrescue.policy.PolicySafetyEvaluator;
import io.github.sovereignrescue.scenario.ScenarioCatalog;
import io.github.sovereignrescue.validation.InputValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EngineTest {
    private final DocumentMapper mapper = new DocumentMapper();
    private final InputValidator validator = new InputValidator();

    @Test
    void sampleInputsAreStrictlyValid() throws Exception {
        DependencyGraph graph = graph("orders-baseline.yaml");
        SovereignPolicy policy = policy("strict-sovereign.yaml");
        ScenarioDefinition scenario = scenario("external-isolation.yaml");

        assertTrue(validator.validate(graph).isEmpty());
        assertTrue(validator.validate(policy).isEmpty());
        assertTrue(validator.validate(scenario, graph).isEmpty());
    }

    @Test
    void validationReportsDuplicatesDanglingEdgesMalformedPoliciesAndUnknownTargets() throws Exception {
        DependencyGraph source = graph("orders-baseline.yaml");
        List<GraphNode> nodes = new ArrayList<>(source.nodes());
        nodes.add(source.nodes().getFirst());
        List<GraphEdge> edges = new ArrayList<>(source.edges());
        GraphEdge edge = source.edges().getFirst();
        edges.add(new GraphEdge("dangling", edge.from(), "missing", edge.relationshipType(),
                edge.criticalPhases(), false, true, null, Map.of()));
        DependencyGraph invalidGraph = new DependencyGraph("1.0", nodes, edges);
        PolicyRule invalidRule = new PolicyRule("bad", "ALLOWED_ACTION_TYPES",
                true, true, Map.of());
        SovereignPolicy invalidPolicy = new SovereignPolicy("1.0", "bad", "Bad",
                BoundaryLocation.INTERNAL, List.of(invalidRule), Map.of());
        ScenarioAction invalidAction = new ScenarioAction("bad", ActionType.NODE_OUTAGE,
                new ScopeSelector(Set.of("missing"), Set.of(), Set.of(), Set.of(), null, Map.of()),
                Map.of());
        ScenarioDefinition invalidScenario = new ScenarioDefinition("1.0", "bad", "Bad",
                "Invalid scenario", List.of("validated"), List.of(invalidAction), "PT1M",
                List.of("target selected"), Map.of(), SafetyClassification.LOGICAL_ONLY);

        assertTrue(validator.validate(invalidGraph).stream()
                .anyMatch(error -> error.code().equals("DUPLICATE_ID")));
        assertTrue(validator.validate(invalidGraph).stream()
                .anyMatch(error -> error.code().equals("DANGLING_EDGE")));
        assertTrue(validator.validate(invalidPolicy).stream()
                .anyMatch(error -> error.code().equals("MALFORMED_POLICY_RULE")));
        assertTrue(validator.validate(invalidScenario, source).stream()
                .anyMatch(error -> error.code().equals("UNKNOWN_SCENARIO_REFERENCE")));
    }

    @Test
    void projectionSelectsTargetsAndFindsTransitiveFailureChainsWithoutMutation() throws Exception {
        DependencyGraph graph = graph("orders-baseline.yaml");
        List<GraphNode> originalNodes = graph.nodes();
        ProjectionResult result = new GraphProjectionEngine().project(
                graph, scenario("external-isolation.yaml"));

        assertTrue(result.unavailableEdgeIds().contains("orders-registry-edge"));
        assertTrue(result.appliedActions().getFirst().selectedEdgeIds()
                .contains("orders-registry-edge"));
        assertTrue(result.phaseImpacts().get(RecoveryPhase.REBUILD).failureChains().stream()
                .anyMatch(chain -> chain.nodePath().equals(List.of("orders", "public-registry"))));
        assertTrue(result.phaseImpacts().get(RecoveryPhase.REBUILD).affectedNodeIds()
                .contains("orders"));
        assertSame(originalNodes, graph.nodes());
    }

    @Test
    void projectionReportsAvailableFallbackWithoutFailureChain() throws Exception {
        ProjectionResult result = new GraphProjectionEngine().project(
                graph("orders-remediated.yaml"), scenario("datastore-outage-failover.yaml"));

        BrokenDependency dependency = result.phaseImpacts().get(RecoveryPhase.RUN)
                .brokenDependencies().stream()
                .filter(item -> item.edgeId().equals("orders-db-edge")).findFirst().orElseThrow();
        assertTrue(dependency.fallbackUsed());
        assertEquals("orders-db-replica", dependency.fallbackNodeId());
        assertTrue(result.phaseImpacts().get(RecoveryPhase.RUN).failureChains().isEmpty());
    }

    @Test
    void policyExecutionConstraintsRejectUnapprovedExternalTarget() throws Exception {
        DependencyGraph graph = graph("orders-baseline.yaml");
        ScenarioDefinition scenario = scenario("registry-outage.yaml");
        ProjectionResult projection = new GraphProjectionEngine().project(graph, scenario);
        PolicySafetyEvaluation evaluation = new PolicySafetyEvaluator().evaluate(
                graph, policy("strict-sovereign.yaml"), scenario, projection);

        assertFalse(evaluation.eligible());
        assertTrue(evaluation.checks().stream().anyMatch(check ->
                check.checkId().equals("approved-targets")
                        && check.status() == PolicyCheckStatus.VIOLATED));
        assertTrue(evaluation.checks().stream().anyMatch(check ->
                check.checkId().equals("target-boundaries")
                        && check.status() == PolicyCheckStatus.VIOLATED));
    }

    @Test
    void nonConstraintPolicyViolationsAreReportedWithoutBlockingLogicalRun() throws Exception {
        DependencyGraph graph = graph("orders-baseline.yaml");
        ScenarioDefinition scenario = scenario("external-isolation.yaml");
        ProjectionResult projection = new GraphProjectionEngine().project(graph, scenario);
        PolicySafetyEvaluation evaluation = new PolicySafetyEvaluator().evaluate(
                graph, policy("strict-sovereign.yaml"), scenario, projection);

        assertTrue(evaluation.eligible());
        assertTrue(evaluation.violations().stream().anyMatch(item -> item.startsWith("boundary:")));
        assertTrue(evaluation.violations().stream().anyMatch(item -> item.startsWith("operator:")));
    }

    @Test
    void liveCapableAdapterIsRejectedWithoutApprovalAndAllowlist() throws Exception {
        CountingLiveAdapter adapter = new CountingLiveAdapter();
        ScenarioActionAdapter.ExecutionContext context = new ScenarioActionAdapter.ExecutionContext(
                "run", "prod", false, null, Set.of(), Duration.ofSeconds(1), Map.of());

        SafeScenarioExecutor.ExecutionOutcome outcome =
                new SafeScenarioExecutor().run(scenario("external-isolation.yaml"), adapter, context);

        assertFalse(outcome.success());
        assertEquals(0, adapter.executions);
        assertEquals(AuditEventType.REJECTED, outcome.auditEvents().getLast().type());
    }

    @Test
    void dryRunNeverExecutesLiveCapableAdapter() throws Exception {
        CountingLiveAdapter adapter = new CountingLiveAdapter();
        ScenarioActionAdapter.ExecutionContext context = new ScenarioActionAdapter.ExecutionContext(
                "run", "prod", true, null, Set.of(), Duration.ofSeconds(1), Map.of());

        SafeScenarioExecutor.ExecutionOutcome outcome =
                new SafeScenarioExecutor().run(scenario("external-isolation.yaml"), adapter, context);

        assertTrue(outcome.success());
        assertEquals(0, adapter.executions);
        assertTrue(outcome.auditEvents().stream()
                .noneMatch(event -> event.type() == AuditEventType.ACTION_EXECUTED));
    }

    @Test
    void disruptionResultContainsOnlyExecutionAndImpactConcerns() throws Exception {
        DisruptionResult result = simulate("run", graph("orders-remediated.yaml"),
                policy("strict-sovereign.yaml"), scenario("registry-outage.yaml"));
        String json = mapper.toJson(result);

        assertTrue(result.applicability().applicable());
        assertTrue(result.policySafety().eligible());
        assertEquals(Set.of("local-registry"), result.applicability().selectedNodeIds());
        assertTrue(result.impactSummary().directNodeIds().contains("local-registry"));
        assertTrue(result.impactSummary().transitiveNodeIds().contains("orders"));
        assertTrue(result.impactSummary().affectedServiceIds().contains("orders"));
        assertFalse(result.auditEvents().isEmpty());
        assertTrue(result.cleanup().result().contains("source graph remains unchanged"));
        assertTrue(json.contains("\"impactSummary\""));
    }

    @Test
    void catalogHasExpectedScenarios() {
        Map<String, ScenarioDefinition> catalog = ScenarioCatalog.builtIns();
        assertEquals(26, catalog.size());
        assertTrue(catalog.keySet().containsAll(Set.of(
                "external-isolation", "external-isolation-redeploy", "registry-outage",
                "package-feed-outage", "external-operator-loss", "identity-outage",
                "monitoring-blackout", "dns-outage", "network-latency",
                "process-pod-failure", "compute-zone-failure", "datastore-outage-failover",
                "secret-key-unavailable", "backup-restore-path-loss",
                "certificate-renewal-failure", "critical-patch-isolated",
                "critical-service-outage", "datastore-latency", "external-api-loss",
                "region-loss", "internal-edge-loss", "local-operator-loss",
                "identity-monitoring-compound", "artifact-supply-chain-loss",
                "data-recovery-double-loss", "key-certificate-compound")));
    }

    @Test
    void everyBuiltInHasMatchingValidEditableYaml() throws Exception {
        Map<String, ScenarioDefinition> catalog = ScenarioCatalog.builtIns();
        Set<String> fileIds = new HashSet<>();
        try (var paths = Files.list(Path.of("samples", "scenarios"))) {
            for (Path path : paths.filter(file -> file.toString().endsWith(".yaml")).toList()) {
                ScenarioDefinition sample = mapper.read(path, ScenarioDefinition.class);
                fileIds.add(sample.id());
                ScenarioDefinition builtIn = catalog.get(sample.id());
                assertNotNull(builtIn, "No built-in for " + path);
                assertEquals(sample.id() + ".yaml", path.getFileName().toString());
                assertEquals(builtIn.name(), sample.name());
                assertEquals(builtIn.description(), sample.description());
                boolean valid = validator.validate(sample, graph("orders-baseline.yaml")).isEmpty()
                        || validator.validate(sample, graph("orders-remediated.yaml")).isEmpty();
                assertTrue(valid, "Scenario does not validate: " + sample.id());
            }
        }
        assertEquals(catalog.keySet(), fileIds);
    }

    @Test
    void compoundAndRegionalScenariosProjectDistinctTargets() throws Exception {
        DependencyGraph graph = graph("orders-remediated.yaml");
        GraphProjectionEngine engine = new GraphProjectionEngine();
        ProjectionResult region = engine.project(graph, ScenarioCatalog.builtIns().get("region-loss"));
        ProjectionResult identityMonitoring = engine.project(
                graph, ScenarioCatalog.builtIns().get("identity-monitoring-compound"));
        ProjectionResult supplyChain = engine.project(
                graph, ScenarioCatalog.builtIns().get("artifact-supply-chain-loss"));
        ProjectionResult edgeLoss = engine.project(
                graph, ScenarioCatalog.builtIns().get("internal-edge-loss"));

        assertTrue(region.unavailableNodeIds().containsAll(Set.of("orders", "orders-compute", "orders-db")));
        assertTrue(identityMonitoring.unavailableNodeIds().containsAll(Set.of("local-identity", "local-monitoring")));
        assertTrue(supplyChain.unavailableNodeIds().containsAll(Set.of("local-registry", "local-feed")));
        assertTrue(edgeLoss.unavailableEdgeIds().contains("orders-keys-edge"));
        assertFalse(edgeLoss.phaseImpacts().get(RecoveryPhase.PATCH).failureChains().isEmpty());
    }

    @Test
    void cliWritesFocusedResultForBuiltInScenario(@TempDir Path temp) throws Exception {
        Path output = temp.resolve("result.json");
        int exit = new SovereignRescueCli().run(new String[]{
                "simulate",
                "--graph", sample("graphs", "orders-remediated.yaml").toString(),
                "--policy", sample("policies", "strict-sovereign.yaml").toString(),
                "--scenario-id", "registry-outage",
                "--output", output.toString(),
                "--run-id", "integration-run"
        });

        assertEquals(0, exit);
        DisruptionResult result = mapper.read(output, DisruptionResult.class);
        assertEquals("registry-outage", result.scenarioId());
        assertTrue(result.applicability().selectedNodeIds().contains("local-registry"));
        assertTrue(result.policySafety().eligible());
    }

    @Test
    void cliReturnsSafetyExitForNonApplicableScenarioAndStillWritesResult(
            @TempDir Path temp) throws Exception {
        Path output = temp.resolve("not-applicable.json");
        int exit = new SovereignRescueCli().run(new String[]{
                "simulate",
                "--graph", sample("graphs", "orders-remediated.yaml").toString(),
                "--policy", sample("policies", "strict-sovereign.yaml").toString(),
                "--scenario-id", "external-api-loss",
                "--output", output.toString()
        });

        assertEquals(SovereignRescueCli.SAFETY_ERROR, exit);
        DisruptionResult result = mapper.read(output, DisruptionResult.class);
        assertFalse(result.applicability().applicable());
        assertEquals(AuditEventType.REJECTED, result.auditEvents().getLast().type());
    }

    private DisruptionResult simulate(
            String runId, DependencyGraph graph, SovereignPolicy policy,
            ScenarioDefinition scenario) {
        return new DisruptionService().simulate(runId, graph, policy, scenario,
                new LogicalSimulationAdapter(),
                new ScenarioActionAdapter.ExecutionContext(runId, "simulation", true, null,
                        Set.of(), Duration.ofSeconds(5), Map.of()));
    }

    private DependencyGraph graph(String name) throws Exception {
        return mapper.read(sample("graphs", name), DependencyGraph.class);
    }

    private SovereignPolicy policy(String name) throws Exception {
        return mapper.read(sample("policies", name), SovereignPolicy.class);
    }

    private ScenarioDefinition scenario(String name) throws Exception {
        return mapper.read(sample("scenarios", name), ScenarioDefinition.class);
    }

    private static Path sample(String folder, String name) {
        return Path.of("samples", folder, name);
    }

    private static final class CountingLiveAdapter implements ScenarioActionAdapter {
        private int executions;
        @Override public String name() { return "counting-live"; }
        @Override public boolean liveCapable() { return true; }
        @Override public boolean supports(ScenarioAction action) { return true; }
        @Override public AdapterResult preflight(ScenarioAction action, ExecutionContext context) {
            return AdapterResult.success("ok");
        }
        @Override public AdapterResult execute(ScenarioAction action, ExecutionContext context) {
            executions++;
            return AdapterResult.success("ok");
        }
        @Override public AdapterResult verify(ScenarioAction action, ExecutionContext context) {
            return AdapterResult.success("ok");
        }
        @Override public AdapterResult rollback(ScenarioAction action, ExecutionContext context) {
            return AdapterResult.success("ok");
        }
    }
}
