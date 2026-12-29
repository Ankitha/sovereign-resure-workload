package com.sovereignrescue.api;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.sovereignrescue.api.EvidenceSupport.*;
import static com.sovereignrescue.api.Models.*;

class EvidenceSupportTest {
    @Test void confidenceCapsUnknownDenominatorAndLatestEvidence() {
        Run run = new Run(); run.id = "run";
        Evidence baseline = evidence(run, "declaration", "declared", "PASS", "static", 100, "{}");
        Evidence simulation = evidence(run, "continuity", "modeled failure", "FAIL", "simulation", 100, "{}");
        Evidence unknown = evidence(run, "data", "not tested", "UNKNOWN", "static", 0, "{}");
        assertThat(baseline.confidence()).isEqualTo(50);
        assertThat(simulation.confidence()).isEqualTo(70);
        assertThat(score(List.of(baseline, simulation, unknown))).isEqualTo(new Score(33, 40));
        Evidence actual = evidence(run, "continuity", "observed recovery", "PASS", "live", 95, "{\"ready\":true}");
        assertThat(score(List.of(baseline, simulation, unknown, actual)).readiness()).isEqualTo(66);
        assertThat(actual.hash()).startsWith("sha256:").hasSize(71);
        assertThat(actual.runId()).isEqualTo("run");
        assertThat(score(List.of())).isEqualTo(new Score(0, 0));
    }
}
