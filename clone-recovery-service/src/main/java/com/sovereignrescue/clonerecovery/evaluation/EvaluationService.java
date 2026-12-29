package com.sovereignrescue.clonerecovery.evaluation;

import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import io.github.sovereignrescue.model.Domain.FailureChain;
import io.github.sovereignrescue.model.Domain.RecoveryPhase;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage 6: evaluate the result with deterministic rules only. The AI suggestion stage
 * (stage 7) is never allowed to compute or override any of these scores or the decision --
 * this class is the single source of truth for that determination.
 */
@Service
public class EvaluationService {

    private final EvaluationProperties properties;

    public EvaluationService(EvaluationProperties properties) {
        this.properties = properties;
    }

    public EvaluationResult evaluate(SimilarityReport similarity, RecoveryTestResult recoveryTest) {
        List<String> failureChain = new ArrayList<>();

        if (similarity.criticalMismatch() || !similarity.passed()) {
            failureChain.addAll(similarity.mismatches());
            return new EvaluationResult(similarity.weightedScore(), 0.0, 0.0, Decision.BLOCKED, failureChain);
        }

        double recoveryReadinessScore = recoveryReadiness(recoveryTest);
        double evidenceConfidenceScore = evidenceConfidence(recoveryTest);

        if (!recoveryTest.recovered()) {
            failureChain.add("Recovery attempt did not complete within the timeout of "
                    + recoveryTest.recoveryTimeout());
            failureChain.addAll(brokenDependencyChain(recoveryTest));
        }

        Decision decision;
        if (recoveryTest.recovered()
                && recoveryReadinessScore >= properties.getPassRecoveryReadinessThreshold()
                && evidenceConfidenceScore >= properties.getPassEvidenceConfidenceThreshold()) {
            decision = Decision.PASS;
        } else if (recoveryTest.recovered()) {
            decision = Decision.CONDITIONAL_PASS;
            failureChain.add("Recovered, but readiness or evidence confidence is below the pass threshold");
        } else {
            decision = Decision.BLOCKED;
        }

        return new EvaluationResult(similarity.weightedScore(), recoveryReadinessScore, evidenceConfidenceScore,
                decision, failureChain);
    }

    private double recoveryReadiness(RecoveryTestResult recoveryTest) {
        if (!recoveryTest.recovered()) {
            return 0.0;
        }
        double ratio = recoveryTest.recoveryTimeout().isZero() ? 0.0
                : (double) recoveryTest.elapsed().toMillis() / recoveryTest.recoveryTimeout().toMillis();
        // Recovering comfortably within the timeout scores higher than recovering just in time.
        return Math.max(0.0, 1.0 - ratio * 0.4);
    }

    private double evidenceConfidence(RecoveryTestResult recoveryTest) {
        double score = 0.4;
        if (recoveryTest.disruptionEvidence() != null && !recoveryTest.disruptionEvidence().auditEvents().isEmpty()) {
            score += 0.3;
        }
        if (recoveryTest.disruptionEvidence() != null && recoveryTest.disruptionEvidence().policySafety().eligible()) {
            score += 0.3;
        }
        return Math.min(1.0, score);
    }

    private List<String> brokenDependencyChain(RecoveryTestResult recoveryTest) {
        List<String> chain = new ArrayList<>();
        if (recoveryTest.disruptionEvidence() == null) {
            return chain;
        }
        var recoverImpact = recoveryTest.disruptionEvidence().projection().phaseImpacts().get(RecoveryPhase.RECOVER);
        if (recoverImpact != null) {
            for (FailureChain failure : recoverImpact.failureChains()) {
                chain.add(failure.summary());
            }
        }
        return chain;
    }
}
