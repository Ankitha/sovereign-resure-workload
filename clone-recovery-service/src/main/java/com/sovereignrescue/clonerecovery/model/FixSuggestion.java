package com.sovereignrescue.clonerecovery.model;

import java.util.List;

/**
 * A grounded fix proposal produced after a BLOCKED or CONDITIONAL_PASS evaluation. The AI
 * never scores or decides pass/fail -- it only explains the failure chain it was given and
 * proposes one allowlisted action, citing the evidence it used. A human must approve this
 * before {@code scenario version, network restriction, recovery timeout, health checks,
 * success conditions, scoring rules} are re-run byte-for-byte identical in the retest.
 */
public record FixSuggestion(
        String id,
        String rootCauseSummary,
        List<String> citedEvidence,
        AllowlistedAction action,
        boolean requiresApproval) {
}
