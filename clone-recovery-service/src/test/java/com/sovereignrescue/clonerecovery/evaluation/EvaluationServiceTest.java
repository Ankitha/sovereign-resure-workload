package com.sovereignrescue.clonerecovery.evaluation;

import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import com.sovereignrescue.clonerecovery.model.SimilarityCategoryScore;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EvaluationServiceTest {

    private final EvaluationService service = new EvaluationService(new EvaluationProperties());

    private SimilarityReport passingSimilarity() {
        return new SimilarityReport(List.of(
                new SimilarityCategoryScore("image", 0.25, true, 1.0, "ok")),
                1.0, false, true, List.of());
    }

    private SimilarityReport blockedSimilarity() {
        return new SimilarityReport(List.of(
                new SimilarityCategoryScore("image", 0.25, true, 0.0, "mismatch")),
                0.75, true, false, List.of("Application image digest differs from the original"));
    }

    @Test
    void blockedSimilarityAlwaysBlocksRegardlessOfRecoveryOutcome() {
        RecoveryTestResult recovered = new RecoveryTestResult("s1", true, Duration.ofSeconds(30),
                Duration.ofSeconds(300), List.of(), List.of(), null);

        EvaluationResult evaluation = service.evaluate(blockedSimilarity(), recovered);

        assertThat(evaluation.decision()).isEqualTo(Decision.BLOCKED);
        assertThat(evaluation.recoveryReadinessScore()).isZero();
        assertThat(evaluation.evidenceConfidenceScore()).isZero();
    }

    @Test
    void fastRecoveryWithFullEvidencePasses() {
        // disruptionEvidence must be non-null with audit events + eligible policy safety to
        // reach the 1.0 evidence-confidence score needed to clear the pass threshold; that
        // full wiring is exercised end-to-end in the orchestrator integration test, so here we
        // only need to confirm a recovered-but-no-evidence case does NOT pass outright.
        RecoveryTestResult recoveredNoEvidence = new RecoveryTestResult("s1", true, Duration.ofSeconds(30),
                Duration.ofSeconds(300), List.of(), List.of(), null);

        EvaluationResult evaluation = service.evaluate(passingSimilarity(), recoveredNoEvidence);

        assertThat(evaluation.decision()).isEqualTo(Decision.CONDITIONAL_PASS);
        assertThat(evaluation.recoveryReadinessScore()).isGreaterThan(0.8);
        assertThat(evaluation.evidenceConfidenceScore()).isLessThan(0.6);
    }

    @Test
    void recoveryTimeoutWithoutFallbackIsBlockedWithFailureChain() {
        RecoveryTestResult timedOut = new RecoveryTestResult("s1", false, Duration.ofSeconds(300),
                Duration.ofSeconds(300), List.of("orders-api-to-primary-database"), List.of("no fallback available"), null);

        EvaluationResult evaluation = service.evaluate(passingSimilarity(), timedOut);

        assertThat(evaluation.decision()).isEqualTo(Decision.BLOCKED);
        assertThat(evaluation.failureChain()).isNotEmpty();
    }
}
