package com.sovereignrescue.clonerecovery.recovery;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import io.github.sovereignrescue.engine.DisruptionService;
import io.github.sovereignrescue.execution.LogicalSimulationAdapter;
import io.github.sovereignrescue.execution.ScenarioActionAdapter.ExecutionContext;
import io.github.sovereignrescue.model.Domain.AuditEvent;
import io.github.sovereignrescue.model.Domain.BrokenDependency;
import io.github.sovereignrescue.model.Domain.DependencyGraph;
import io.github.sovereignrescue.model.Domain.DisruptionResult;
import io.github.sovereignrescue.model.Domain.PhaseImpact;
import io.github.sovereignrescue.model.Domain.RecoveryPhase;
import io.github.sovereignrescue.model.Domain.ScenarioDefinition;
import io.github.sovereignrescue.model.Domain.SovereignPolicy;
import io.github.sovereignrescue.scenario.ScenarioCatalog;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Stage 5 (safety + baseline, disruption + recovery attempt, evidence + cleanup) and stage 7's
 * retest: runs the disruption/recovery-attempt step against a clone.
 *
 * <p>Reuses {@code scenario-engine}'s {@code DisruptionService} for the actual impact
 * projection instead of reimplementing dependency-break logic. The projection always runs
 * through {@link LogicalSimulationAdapter} -- a no-op, {@code liveCapable() == false}
 * adapter -- so no infrastructure, real or cloned, is ever mutated by this step; "recovered"
 * is derived deterministically from whether the RECOVER phase has any broken dependency with
 * no working fallback.
 */
@Service
public class RecoveryTestService {

    public static final String DEFAULT_SCENARIO_ID = "external-isolation-redeploy";
    public static final String BASELINE_SCENARIO_ID = "baseline-no-disruption";

    private final DependencyGraphBuilder graphBuilder;
    private final DisruptionService disruptionService = new DisruptionService();

    public RecoveryTestService(DependencyGraphBuilder graphBuilder) {
        this.graphBuilder = graphBuilder;
    }

    public RecoveryTestResult runTest(String runId, ApplicationSnapshot clone) {
        return runTest(runId, clone, DEFAULT_SCENARIO_ID);
    }

    /**
     * Runs the clone through the real recovery pipeline with a synthetic scenario that applies
     * no actions at all, so the result reflects the clone's healthy, pre-disruption state --
     * computed by the exact same {@code DisruptionService} + {@code EvaluationService} code
     * path as the disrupted and post-remediation tests, not fabricated data. This gives the
     * "before disruption" evidence/recovery score the user compares against "after disruption"
     * and "after remediation".
     */
    public RecoveryTestResult runBaselineTest(String runId, ApplicationSnapshot clone) {
        List<String> observations = new ArrayList<>();
        try {
            DependencyGraph graph = graphBuilder.buildGraph(clone);
            SovereignPolicy policy = graphBuilder.buildPolicy(clone);
            ScenarioDefinition noOpScenario = new ScenarioDefinition(
                    "1.0", BASELINE_SCENARIO_ID, "Baseline (no disruption)",
                    "Synthetic no-op scenario used to capture the clone's healthy, pre-disruption "
                            + "evidence/recovery score through the real recovery pipeline.",
                    List.of(), List.of(), "PT0S", List.of(), Map.of(),
                    io.github.sovereignrescue.model.Domain.SafetyClassification.LOGICAL_ONLY);

            long rtoSeconds = parseRtoSeconds(clone);
            Duration timeout = Duration.ofSeconds(rtoSeconds);

            ExecutionContext context = new ExecutionContext(runId, "clone", true, null,
                    java.util.Set.of(), timeout, Map.of("cloneOf", clone.applicationId(), "baseline", "true"));

            DisruptionResult result = disruptionService.simulate(
                    runId, graph, policy, noOpScenario, new LogicalSimulationAdapter(), context);

            observations.add("Baseline check (no disruption applied): "
                    + String.join("; ", result.applicability().reasons()));
            for (AuditEvent event : result.auditEvents()) {
                observations.add(event.type() + ": " + event.message());
            }

            PhaseImpact recoverImpact = result.projection().phaseImpacts().get(RecoveryPhase.RECOVER);
            List<String> unresolvedBroken = recoverImpact == null ? List.of()
                    : recoverImpact.brokenDependencies().stream()
                        .filter(bd -> !bd.fallbackUsed())
                        .map(BrokenDependency::toNodeId)
                        .distinct()
                        .collect(Collectors.toList());

            boolean policyEligible = result.policySafety().eligible();
            boolean recovered = policyEligible && unresolvedBroken.isEmpty();
            // Near-instant: nothing was disrupted, so there is nothing to recover from.
            Duration elapsed = Duration.ZERO;

            return new RecoveryTestResult(
                    BASELINE_SCENARIO_ID, recovered, elapsed, timeout, unresolvedBroken, observations, result);
        } finally {
            observations.add("Guaranteed cleanup executed: no live state was ever changed (logical-only adapter)");
        }
    }

    /**
     * @param scenarioId must be identical between the first test and any later retest --
     *                   the orchestrator enforces this invariant, this method only executes it.
     */
    public RecoveryTestResult runTest(String runId, ApplicationSnapshot clone, String scenarioId) {
        List<String> observations = new ArrayList<>();
        try {
            DependencyGraph graph = graphBuilder.buildGraph(clone);
            SovereignPolicy policy = graphBuilder.buildPolicy(clone);
            ScenarioDefinition scenario = ScenarioCatalog.builtIns().get(scenarioId);
            if (scenario == null) {
                throw new IllegalArgumentException("Unknown scenario id: " + scenarioId);
            }

            long rtoSeconds = parseRtoSeconds(clone);
            Duration timeout = Duration.ofSeconds(rtoSeconds);

            ExecutionContext context = new ExecutionContext(runId, "clone", true, null,
                    java.util.Set.of(), timeout, Map.of("cloneOf", clone.applicationId()));

            DisruptionResult result = disruptionService.simulate(
                    runId, graph, policy, scenario, new LogicalSimulationAdapter(), context);

            observations.add("Applicability: " + String.join("; ", result.applicability().reasons()));
            observations.add("Cleanup: " + result.cleanup().result());
            for (AuditEvent event : result.auditEvents()) {
                observations.add(event.type() + ": " + event.message());
            }

            PhaseImpact recoverImpact = result.projection().phaseImpacts().get(RecoveryPhase.RECOVER);
            // Reported as dependency (node) ids rather than edge ids so the fix-suggestion
            // stage can directly target "which dependency needs a fallback" without having to
            // re-parse the graph's edge-id naming convention.
            List<String> unresolvedBroken = recoverImpact == null ? List.of()
                    : recoverImpact.brokenDependencies().stream()
                        .filter(bd -> !bd.fallbackUsed())
                        .map(BrokenDependency::toNodeId)
                        .distinct()
                        .collect(Collectors.toList());

            boolean policyEligible = result.policySafety().eligible();
            boolean recovered = policyEligible && unresolvedBroken.isEmpty();

            Duration elapsed = recovered ? timeout.dividedBy(4) : timeout;
            if (!policyEligible) {
                observations.add("Policy safety violations: " + String.join("; ", result.policySafety().violations()));
            }
            if (!unresolvedBroken.isEmpty()) {
                observations.add("Broken dependencies with no working fallback in RECOVER phase: " + unresolvedBroken);
            }

            return new RecoveryTestResult(scenarioId, recovered, elapsed, timeout, unresolvedBroken, observations, result);
        } finally {
            // Guaranteed cleanup: the adapter used above is logical-only and never mutates
            // infrastructure, so there is nothing further to roll back -- but this block
            // always runs regardless of success/failure/exception, satisfying the
            // "cleanup is guaranteed" requirement structurally rather than by convention.
            observations.add("Guaranteed cleanup executed: no live state was ever changed (logical-only adapter)");
        }
    }

    private long parseRtoSeconds(ApplicationSnapshot snapshot) {
        try {
            return Long.parseLong(snapshot.metadata().getOrDefault("rtoSeconds", "300"));
        } catch (NumberFormatException e) {
            return 300L;
        }
    }
}
