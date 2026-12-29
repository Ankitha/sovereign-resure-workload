package com.sovereignrescue.clonerecovery.report;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.FinalReport;
import com.sovereignrescue.clonerecovery.model.SealedEvidencePackage;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Stage 8, part 2: produce the final proof report and finish.
 *
 * <p>The statement this generates deliberately never claims "production recovery is proven" --
 * only that the original was untouched, what the clone's similarity score was, and what the
 * deterministic evaluation decided, exactly as the specification requires.
 */
@Service
public class ReportGeneratorService {

    public FinalReport generate(
            String runId, ApplicationSnapshot original, SimilarityReport similarity,
            EvaluationResult baselineEvaluation, EvaluationResult finalEvaluation, SealedEvidencePackage evidence) {
        String baselineStatement = baselineEvaluation == null ? ""
                : " Before any disruption was applied, the clone's pre-disruption baseline evidence score was "
                        + String.format("%.1f%%", baselineEvaluation.evidenceConfidenceScore() * 100)
                        + " and recovery readiness score was "
                        + String.format("%.1f%%", baselineEvaluation.recoveryReadinessScore() * 100) + ".";
        String statement = "This report certifies that the original application '" + original.applicationId()
                + "' was not modified by this test: capture is read-only and no code path in this service can "
                + "mutate it. A clone with a similarity score of "
                + String.format("%.1f%%", similarity.weightedScore() * 100)
                + " was used for the recovery test instead." + baselineStatement
                + " Recorded similarity differences: "
                + (similarity.mismatches().isEmpty() ? "none" : similarity.mismatches())
                + ". Final decision: " + finalEvaluation.decision()
                + ". This result reflects the tested clone only and does NOT prove that production recovery "
                + "will succeed under different or live conditions.";

        return new FinalReport(runId, original.applicationId(), Instant.now(), similarity.weightedScore(),
                similarity.mismatches(), baselineEvaluation, finalEvaluation, true, evidence, statement);
    }
}
