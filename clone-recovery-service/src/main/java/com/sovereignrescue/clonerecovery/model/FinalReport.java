package com.sovereignrescue.clonerecovery.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.time.Instant;
import java.util.List;

/**
 * The final, sealed proof report for a run. Deliberately does not, and must never, claim
 * "production recovery is proven" -- it states only that the original was untouched and what
 * similarity score and differences the tested clone had.
 *
 * <p>{@code baselineEvaluation} is the same deterministic evaluation computed before any
 * disruption was applied to the clone (an empty, no-op scenario run through the real recovery
 * pipeline), so the sealed evidence documents scores before disruption, after disruption
 * ({@code finalEvaluation} when no fix was needed), and after AI-suggested remediation
 * ({@code finalEvaluation} when a fix was applied and the clone was retested) side by side.
 */
public record FinalReport(
        String runId,
        String applicationId,
        Instant generatedAt,
        @JsonSerialize(using = PercentageSerializer.class) double cloneSimilarityScore,
        List<String> similarityDifferences,
        EvaluationResult baselineEvaluation,
        EvaluationResult finalEvaluation,
        boolean originalUntouched,
        SealedEvidencePackage evidence,
        String statement) {
}
