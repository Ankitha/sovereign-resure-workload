package com.sovereignrescue.clonerecovery.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.util.List;

/**
 * Result of comparing a clone against the original before any disruption test is allowed to
 * run. {@code passed} is false whenever the weighted score is below the configured threshold
 * OR any critical category mismatched, regardless of the overall average -- a single critical
 * mismatch always blocks the test.
 *
 * <p>{@code weightedScore} is always 0.0-1.0 internally (that is what {@code passed} is computed
 * against); only its JSON representation is percentage-formatted, via {@link PercentageSerializer}.
 */
public record SimilarityReport(
        List<SimilarityCategoryScore> categories,
        @JsonSerialize(using = PercentageSerializer.class) double weightedScore,
        boolean criticalMismatch,
        boolean passed,
        List<String> mismatches) {
}
