package com.sovereignrescue.clonerecovery.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.util.List;

/**
 * Deterministic evaluation of a {@link RecoveryTestResult} against a {@link SimilarityReport}.
 * Every field here is computed by rules, never by the AI suggestion stage.
 *
 * <p>The three score fields are always 0.0-1.0 internally (that is what every threshold
 * comparison in {@code EvaluationService} and every existing test operates on); only their JSON
 * representation is percentage-formatted, via {@link PercentageSerializer}.
 */
public record EvaluationResult(
        @JsonSerialize(using = PercentageSerializer.class) double cloneSimilarityScore,
        @JsonSerialize(using = PercentageSerializer.class) double recoveryReadinessScore,
        @JsonSerialize(using = PercentageSerializer.class) double evidenceConfidenceScore,
        Decision decision,
        List<String> failureChain) {
}
