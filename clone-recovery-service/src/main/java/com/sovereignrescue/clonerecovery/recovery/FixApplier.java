package com.sovereignrescue.clonerecovery.recovery;

import com.sovereignrescue.clonerecovery.model.AllowlistedActionType;
import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import com.sovereignrescue.clonerecovery.model.FixSuggestion;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stage 7 (part 3, prerequisite): materializes an approved, allowlisted fix onto the clone's
 * dependency configuration before the identical retest runs.
 *
 * <p>Without this step a retest with the exact same scenario against the exact same clone
 * configuration would always reproduce the exact same result, making the "suggest a fix, get
 * approval, retest" stage a no-op. This class is the one place that is allowed to change the
 * clone's configuration in response to an approved {@link FixSuggestion} -- and only in the
 * narrow, reversible ways described by {@link AllowlistedActionType}. It never touches the
 * scenario id, timeout, health checks or scoring rules, which remain byte-for-byte identical
 * between the first test and the retest.
 */
@Component
public class FixApplier {

    private static final String FALLBACK_SUFFIX = "-local-fallback";

    /**
     * Returns a new {@link ApplicationSnapshot} with the approved fix applied, or the same
     * snapshot unchanged if the action type does not require a structural change (for example
     * {@code ADJUST_HEALTH_CHECK_THRESHOLD}, which is a test-verification tweak, not a
     * dependency-graph change, and {@code NONE_NO_SAFE_FIX}).
     */
    public ApplicationSnapshot apply(ApplicationSnapshot cloneSnapshot, FixSuggestion suggestion) {
        if (suggestion == null || suggestion.action() == null
                || suggestion.action().type() != AllowlistedActionType.ADD_FALLBACK_ROUTE) {
            return cloneSnapshot;
        }

        Set<String> targetDependencyIds = parseDependencyIds(suggestion.action().parameters().get("dependencyIds"));
        if (targetDependencyIds.isEmpty()) {
            return cloneSnapshot;
        }

        List<DependencySpec> updated = new ArrayList<>();
        List<DependencySpec> newFallbackNodes = new ArrayList<>();
        for (DependencySpec dep : cloneSnapshot.dependencies()) {
            if (targetDependencyIds.contains(dep.id()) && dep.fallbackId() == null) {
                String fallbackId = dep.id() + FALLBACK_SUFFIX;
                newFallbackNodes.add(new DependencySpec(
                        fallbackId, dep.name() + " (local fallback)", dep.type(), BoundaryLocation.INTERNAL,
                        dep.criticality(), false, fallbackId, dep.criticalPhases(), "local://" + fallbackId));
                updated.add(new DependencySpec(
                        dep.id(), dep.name(), dep.type(), dep.boundaryLocation(), dep.criticality(),
                        dep.required(), fallbackId, dep.criticalPhases(), dep.endpoint()));
            } else {
                updated.add(dep);
            }
        }
        updated.addAll(newFallbackNodes);

        return new ApplicationSnapshot(
                cloneSnapshot.applicationId(), cloneSnapshot.imageReference(), cloneSnapshot.imageDigest(),
                cloneSnapshot.configHash(), cloneSnapshot.capturedAt(), updated,
                cloneSnapshot.secretNames(), cloneSnapshot.metadata());
    }

    private Set<String> parseDependencyIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String id : csv.split(",")) {
            String trimmed = id.trim();
            if (!trimmed.isEmpty()) {
                ids.add(trimmed);
            }
        }
        return ids;
    }
}
