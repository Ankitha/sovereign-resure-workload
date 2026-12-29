package com.sovereignrescue.clonerecovery.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;

/**
 * Score for a single weighted similarity category (see {@code #similarity} section of the
 * clone-based recovery workflow specification). {@code score} is normalized 0..1, where 1
 * means the clone perfectly matches the original for this category; its JSON representation is
 * percentage-formatted via {@link PercentageSerializer}.
 */
public record SimilarityCategoryScore(
        String category,
        double weight,
        boolean critical,
        @JsonSerialize(using = PercentageSerializer.class) double score,
        String notes) {
}
