package com.sovereignrescue.clonerecovery.model;

/**
 * Final decision for a recovery test run. AI never assigns this value -- it is always
 * produced by {@code EvaluationService}'s deterministic rules.
 */
public enum Decision {
    PASS,
    CONDITIONAL_PASS,
    BLOCKED
}
