package com.sovereignrescue.clonerecovery.model;

public enum RunStatus {
    CREATED,
    CAPTURED,
    CLONED,
    SIMILARITY_CHECKED,
    BASELINE_EVALUATED,
    BLOCKED_SIMILARITY,
    AWAITING_TEST_APPROVAL,
    TESTED,
    EVALUATED,
    AWAITING_FIX_APPROVAL,
    RETESTED,
    FINAL_EVALUATED,
    SEALED,
    FAILED
}
