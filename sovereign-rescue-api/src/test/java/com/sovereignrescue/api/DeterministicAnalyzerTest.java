package com.sovereignrescue.api;

import org.junit.jupiter.api.Test;
import java.util.List;
import static com.sovereignrescue.api.Models.*;
import static org.assertj.core.api.Assertions.*;

class DeterministicAnalyzerTest {

    private Workload workload(List<Dependency> dependencies) {
        return new Workload("w", "Orders API", "sovereign-demo", "static", "Payments", "Production",
                "Tier 1", 300, 60, "Deployment YAML", dependencies, List.of(), "UNVALIDATED", "2026-01-01T00:00:00Z");
    }

    private Run runWith(String mode, Evidence... evidence) {
        Run run = new Run();
        run.id = "run";
        run.mode = mode;
        run.evidence.addAll(List.of(evidence));
        return run;
    }

    @Test void citesOnlyEvidenceIdsThatExistInTheRun() {
        Run run = runWith("simulation");
        Evidence failing = EvidenceSupport.evidence(run, "Continuity of image app:1", "Modelled startup failure", "FAIL", "simulation", 60, "{}");
        Evidence unknown = EvidenceSupport.evidence(run, "recovery-demonstrated", "Not exercised", "UNKNOWN", "static", 0, "{}");
        run.evidence.add(failing);
        run.evidence.add(unknown);

        Advisor advisor = new DeterministicAnalyzer().analyze(workload(List.of(
                new Dependency("d1", "app:1", "image", "external", true, "detail"))), run);

        assertThat(advisor.evidenceReferences()).isNotEmpty()
                .containsAnyOf(failing.id())
                .allSatisfy(id -> assertThat(run.evidence).anyMatch(e -> e.id().equals(id)));
    }

    @Test void isNeverLabelledAsModelOutputAndNeverChangesScores() {
        Run run = runWith("simulation");
        run.evidence.add(EvidenceSupport.evidence(run, "recovery-demonstrated", "Not exercised", "UNKNOWN", "static", 0, "{}"));
        Scores before = run.scores;

        Advisor advisor = new DeterministicAnalyzer().analyze(workload(List.of()), run);

        assertThat(advisor.source()).isEqualTo("deterministic").isNotEqualTo("ollama");
        assertThat(run.scores).isEqualTo(before);
    }

    @Test void doesNotPresentASimulatedFailureAsAnObservedOne() {
        Run simulated = runWith("simulation");
        simulated.evidence.add(EvidenceSupport.evidence(simulated, "Continuity of image app:1", "Modelled failure", "FAIL", "simulation", 60, "{}"));
        Run live = runWith("live");
        live.evidence.add(EvidenceSupport.evidence(live, "Continuity of image app:1", "Observed failure", "FAIL", "live", 95, "{}"));
        List<Dependency> dependencies = List.of(new Dependency("d1", "app:1", "image", "external", true, "detail"));

        DeterministicAnalyzer analyzer = new DeterministicAnalyzer();
        assertThat(analyzer.analyze(workload(dependencies), simulated).rootCause()).contains("not observed");
        assertThat(analyzer.analyze(workload(dependencies), live).rootCause()).contains("observed in the cluster");
    }

    @Test void promisesNoNumericScoreImprovement() {
        Run run = runWith("simulation");
        run.evidence.add(EvidenceSupport.evidence(run, "recovery-demonstrated", "Not exercised", "UNKNOWN", "static", 0, "{}"));

        Advisor advisor = new DeterministicAnalyzer().analyze(workload(List.of(
                new Dependency("d1", "app:1", "image", "external", true, "detail"))), run);

        assertThat(advisor.riskReduction()).contains("Qualitative only").doesNotContain("%");
        assertThat(advisor.actions()).isNotEmpty();
        assertThat(advisor.retestPlan()).isNotEmpty();
        assertThat(advisor.failureChain()).isNotEmpty();
    }
}
