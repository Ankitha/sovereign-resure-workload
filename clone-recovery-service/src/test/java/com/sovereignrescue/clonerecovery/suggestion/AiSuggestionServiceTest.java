package com.sovereignrescue.clonerecovery.suggestion;

import com.sovereignrescue.clonerecovery.model.AllowlistedAction;
import com.sovereignrescue.clonerecovery.model.AllowlistedActionType;
import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.FixSuggestion;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AiSuggestionServiceTest {

    private final AiSuggestionService service = new AiSuggestionService();

    @Test
    void passRequiresNoFixAndIsNotApprovable() {
        EvaluationResult pass = new EvaluationResult(1.0, 1.0, 1.0, Decision.PASS, List.of());
        RecoveryTestResult recovered = new RecoveryTestResult("s1", true, Duration.ofSeconds(30),
                Duration.ofSeconds(300), List.of(), List.of(), null);

        FixSuggestion suggestion = service.suggest(pass, recovered);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.NONE_NO_SAFE_FIX);
        assertThat(suggestion.requiresApproval()).isFalse();
    }

    @Test
    void brokenDependencyWithoutFallbackSuggestsAddFallbackRoute() {
        EvaluationResult blocked = new EvaluationResult(1.0, 0.0, 0.0, Decision.BLOCKED,
                List.of("Recovery attempt did not complete"));
        RecoveryTestResult timedOut = new RecoveryTestResult("s1", false, Duration.ofSeconds(300),
                Duration.ofSeconds(300), List.of("orders-api-to-primary-database"), List.of(), null);

        FixSuggestion suggestion = service.suggest(blocked, timedOut);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.ADD_FALLBACK_ROUTE);
        assertThat(suggestion.requiresApproval()).isTrue();
        assertThat(suggestion.citedEvidence()).isNotEmpty();
    }

    @Test
    void conditionalPassSuggestsHealthCheckAdjustment() {
        EvaluationResult conditional = new EvaluationResult(1.0, 0.7, 0.5, Decision.CONDITIONAL_PASS,
                List.of("Recovered, but readiness or evidence confidence is below the pass threshold"));
        RecoveryTestResult recovered = new RecoveryTestResult("s1", true, Duration.ofSeconds(250),
                Duration.ofSeconds(300), List.of(), List.of(), null);

        FixSuggestion suggestion = service.suggest(conditional, recovered);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.ADJUST_HEALTH_CHECK_THRESHOLD);
    }

    @Test
    void blockedWithNoBrokenDependencyEvidenceProposesNoUngroundedFix() {
        EvaluationResult blocked = new EvaluationResult(1.0, 0.0, 0.0, Decision.BLOCKED,
                List.of("Policy safety violations: some-check"));
        RecoveryTestResult recoveredButPolicyIneligible = new RecoveryTestResult("s1", false, Duration.ofSeconds(300),
                Duration.ofSeconds(300), List.of(), List.of(), null);

        FixSuggestion suggestion = service.suggest(blocked, recoveredButPolicyIneligible);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.NONE_NO_SAFE_FIX);
        assertThat(suggestion.requiresApproval()).isTrue();
    }

    @Test
    void modelSuggestedActionIsUsedWhenTheOptionalOllamaClientProposesAnAllowlistedAction() {
        OllamaRemediationClient stubClient = new OllamaRemediationClient(new OllamaProperties()) {
            @Override
            public Optional<AllowlistedAction> suggestAction(String rootCauseSummary, List<String> citedEvidence) {
                return Optional.of(new AllowlistedAction(AllowlistedActionType.RETRY_WITH_BACKOFF,
                        "Model-suggested: retry with backoff", Map.of()));
            }
        };
        AiSuggestionService serviceWithModel = new AiSuggestionService(stubClient);

        EvaluationResult blocked = new EvaluationResult(1.0, 0.0, 0.0, Decision.BLOCKED,
                List.of("Recovery attempt did not complete"));
        RecoveryTestResult timedOut = new RecoveryTestResult("s1", false, Duration.ofSeconds(300),
                Duration.ofSeconds(300), List.of("orders-api-to-primary-database"), List.of(), null);

        FixSuggestion suggestion = serviceWithModel.suggest(blocked, timedOut);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.RETRY_WITH_BACKOFF);
        assertThat(suggestion.action().description()).isEqualTo("Model-suggested: retry with backoff");
    }

    @Test
    void ruleBasedFallbackIsUsedWhenTheModelDeclinesToSuggestAnything() {
        OllamaRemediationClient stubClient = new OllamaRemediationClient(new OllamaProperties()) {
            @Override
            public Optional<AllowlistedAction> suggestAction(String rootCauseSummary, List<String> citedEvidence) {
                return Optional.empty();
            }
        };
        AiSuggestionService serviceWithModel = new AiSuggestionService(stubClient);

        EvaluationResult blocked = new EvaluationResult(1.0, 0.0, 0.0, Decision.BLOCKED,
                List.of("Recovery attempt did not complete"));
        RecoveryTestResult timedOut = new RecoveryTestResult("s1", false, Duration.ofSeconds(300),
                Duration.ofSeconds(300), List.of("orders-api-to-primary-database"), List.of(), null);

        FixSuggestion suggestion = serviceWithModel.suggest(blocked, timedOut);

        assertThat(suggestion.action().type()).isEqualTo(AllowlistedActionType.ADD_FALLBACK_ROUTE);
    }
}
