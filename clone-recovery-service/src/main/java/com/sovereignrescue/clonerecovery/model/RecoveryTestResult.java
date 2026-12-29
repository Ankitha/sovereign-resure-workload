package com.sovereignrescue.clonerecovery.model;

import io.github.sovereignrescue.model.Domain.DisruptionResult;

import java.time.Duration;
import java.util.List;

/**
 * Outcome of running one disruption + recovery attempt against the clone. {@code
 * disruptionEvidence} is the raw, unmodified result from {@code scenario-engine}'s
 * {@code DisruptionService} -- it is embedded verbatim as evidence rather than summarized, so
 * nothing about "what broke and why" is lost or reinterpreted.
 */
public record RecoveryTestResult(
        String scenarioId,
        boolean recovered,
        Duration elapsed,
        Duration recoveryTimeout,
        /** Dependency (node) ids -- not edge ids -- that had no working fallback in the RECOVER phase. */
        List<String> brokenDependencyIds,
        List<String> observations,
        DisruptionResult disruptionEvidence) {
}
