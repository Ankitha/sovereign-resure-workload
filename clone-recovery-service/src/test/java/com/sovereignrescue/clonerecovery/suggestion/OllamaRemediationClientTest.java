package com.sovereignrescue.clonerecovery.suggestion;

import com.sovereignrescue.clonerecovery.model.AllowlistedAction;
import com.sovereignrescue.clonerecovery.model.AllowlistedActionType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the guardrail parsing logic directly (no real Ollama server involved): every case
 * here is about what {@link OllamaRemediationClient} accepts or rejects from a model response.
 */
class OllamaRemediationClientTest {

    private final OllamaProperties disabledProperties = new OllamaProperties();
    private final OllamaRemediationClient client = new OllamaRemediationClient(disabledProperties);

    @Test
    void disabledClientNeverCallsOutAndReturnsEmpty() {
        Optional<AllowlistedAction> suggestion = client.suggestAction("root cause", List.of("evidence"));

        assertThat(suggestion).isEmpty();
    }

    @Test
    void wellFormedAllowlistedResponseIsAccepted() {
        Optional<AllowlistedAction> action = client.parseAllowlistedAction(
                "{\"actionType\": \"ADD_FALLBACK_ROUTE\", \"description\": \"Add a fallback route\", "
                        + "\"parameters\": {\"dependencyIds\": \"primary-database\"}}");

        assertThat(action).isPresent();
        assertThat(action.get().type()).isEqualTo(AllowlistedActionType.ADD_FALLBACK_ROUTE);
        assertThat(action.get().description()).isEqualTo("Add a fallback route");
        assertThat(action.get().parameters()).containsEntry("dependencyIds", "primary-database");
    }

    @Test
    void responseWrappedInProseOrCodeFencesIsStillParsed() {
        Optional<AllowlistedAction> action = client.parseAllowlistedAction(
                "Sure, here you go:\n```json\n{\"actionType\": \"RETRY_WITH_BACKOFF\", "
                        + "\"description\": \"Retry with backoff\"}\n```");

        assertThat(action).isPresent();
        assertThat(action.get().type()).isEqualTo(AllowlistedActionType.RETRY_WITH_BACKOFF);
    }

    @Test
    void actionOutsideTheAllowlistIsRejected() {
        Optional<AllowlistedAction> action = client.parseAllowlistedAction(
                "{\"actionType\": \"RESTART_THE_ORIGINAL_APPLICATION\", \"description\": \"do something risky\"}");

        assertThat(action).isEmpty();
    }

    @Test
    void missingDescriptionIsRejected() {
        Optional<AllowlistedAction> action = client.parseAllowlistedAction(
                "{\"actionType\": \"ADD_FALLBACK_ROUTE\"}");

        assertThat(action).isEmpty();
    }

    @Test
    void malformedJsonIsRejected() {
        Optional<AllowlistedAction> action = client.parseAllowlistedAction("not json at all");

        assertThat(action).isEmpty();
    }
}
