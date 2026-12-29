package com.sovereignrescue.clonerecovery.suggestion;

import com.sovereignrescue.clonerecovery.model.AllowlistedAction;
import com.sovereignrescue.clonerecovery.model.AllowlistedActionType;
import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.FixSuggestion;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Stage 7: use AI to suggest a fix.
 *
 * <p>This stage is deliberately grounded rather than a call to an open-ended model: every
 * suggestion it produces (a) cites the specific evidence lines the decision was based on, (b) is
 * drawn from a closed allowlist of reversible, configuration-level actions in {@link
 * AllowlistedActionType}, and (c) never computes or overrides a score or decision -- those come
 * only from {@code EvaluationService}. A human must still approve the suggestion before any
 * retest runs.
 *
 * <p>An optional, locally-hosted SLM (served via Ollama -- see {@link OllamaRemediationClient})
 * can be consulted to help pick which allowlisted action fits best, but it is never required and
 * never trusted blindly: it is disabled by default, and this service always falls back to the
 * deterministic rule-based action below whenever the model is disabled, unreachable, or proposes
 * anything outside the allowlist.
 */
@Service
public class AiSuggestionService {

    private final OllamaRemediationClient ollamaRemediationClient;

    /** Used by callers (including existing tests) that only want the deterministic behaviour. */
    public AiSuggestionService() {
        this(null);
    }

    @Autowired
    public AiSuggestionService(OllamaRemediationClient ollamaRemediationClient) {
        this.ollamaRemediationClient = ollamaRemediationClient;
    }

    public FixSuggestion suggest(EvaluationResult evaluation, RecoveryTestResult recoveryTest) {
        List<String> citedEvidence = new ArrayList<>(evaluation.failureChain());
        citedEvidence.addAll(recoveryTest.observations());

        if (evaluation.decision() == Decision.PASS) {
            return new FixSuggestion(newId(), "No issues detected; the clone recovered within policy.",
                    citedEvidence, noSafeFix("No fix is required"), false);
        }

        if (!recoveryTest.brokenDependencyIds().isEmpty()) {
            String rootCauseSummary = "Recovery failed because " + recoveryTest.brokenDependencyIds()
                    + " had no working fallback during the RECOVER phase.";
            AllowlistedAction action = modelSuggestedAction(rootCauseSummary, citedEvidence)
                    .orElseGet(() -> new AllowlistedAction(AllowlistedActionType.ADD_FALLBACK_ROUTE,
                            "Configure a fallback route for the dependency/dependencies that broke during recovery "
                                    + "without a working fallback: " + recoveryTest.brokenDependencyIds(),
                            Map.of("dependencyIds", String.join(",", recoveryTest.brokenDependencyIds()))));
            return new FixSuggestion(newId(), rootCauseSummary, citedEvidence, action, true);
        }

        if (evaluation.decision() == Decision.CONDITIONAL_PASS) {
            String rootCauseSummary = "Recovery completed but scored below the pass threshold for readiness or evidence confidence.";
            AllowlistedAction action = modelSuggestedAction(rootCauseSummary, citedEvidence)
                    .orElseGet(() -> new AllowlistedAction(AllowlistedActionType.ADJUST_HEALTH_CHECK_THRESHOLD,
                            "Recovery succeeded but readiness/evidence confidence was below the pass threshold; "
                                    + "tighten health-check verification before declaring recovery complete.",
                            Map.of()));
            return new FixSuggestion(newId(), rootCauseSummary, citedEvidence, action, true);
        }

        // Blocked with no broken-dependency evidence to act on (e.g. a policy safety
        // violation) -- there is no allowlisted action that can safely address this, so the
        // suggestion must say so rather than propose something ungrounded. The model is not
        // consulted here either: with no broken-dependency evidence there is nothing grounded
        // for it to act on.
        return new FixSuggestion(newId(),
                "The test was blocked for a reason outside the allowlisted fix actions (see cited evidence); "
                        + "a human must investigate before any retest.",
                citedEvidence, noSafeFix("No allowlisted action addresses this failure"), true);
    }

    /**
     * Consults the optional local SLM, if configured, to help choose which allowlisted action
     * fits best. Returns empty whenever the model should not or cannot be trusted for this call,
     * so the caller always has the deterministic rule-based action as a fallback.
     */
    private Optional<AllowlistedAction> modelSuggestedAction(String rootCauseSummary, List<String> citedEvidence) {
        if (ollamaRemediationClient == null) {
            return Optional.empty();
        }
        return ollamaRemediationClient.suggestAction(rootCauseSummary, citedEvidence);
    }

    private AllowlistedAction noSafeFix(String description) {
        return new AllowlistedAction(AllowlistedActionType.NONE_NO_SAFE_FIX, description, Map.of());
    }

    private String newId() {
        return "fix-" + UUID.randomUUID();
    }
}

