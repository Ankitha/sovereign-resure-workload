package com.sovereignrescue.clonerecovery.suggestion;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sovereignrescue.clonerecovery.model.AllowlistedAction;
import com.sovereignrescue.clonerecovery.model.AllowlistedActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Consults a small, locally-hosted language model (served by Ollama, typically running in the
 * {@code ollama/ollama} Docker container described in {@code docker-compose.yml}) to help pick
 * a remediation action.
 *
 * <p>This client is a narrow, heavily-guarded advisor, not a decision-maker:
 * <ul>
 *   <li>It is only ever consulted when {@link OllamaProperties#isEnabled()} is {@code true} --
 *       off by default, so no network call happens unless explicitly opted in.</li>
 *   <li>The model is asked to return exactly one JSON object naming one {@link
 *       AllowlistedActionType}. Anything it returns that is not one of those closed, reversible,
 *       configuration-level actions is rejected here and never reaches the caller.</li>
 *   <li>Any failure -- disabled, unreachable, timeout, malformed response, or an unlisted action
 *       -- results in {@link Optional#empty()}, so {@code AiSuggestionService} always has a safe,
 *       deterministic rule-based fallback to use instead.</li>
 *   <li>It never computes or overrides a score or PASS/CONDITIONAL_PASS/BLOCKED decision; those
 *       remain exclusively {@code EvaluationService}'s responsibility.</li>
 * </ul>
 */
@Component
public class OllamaRemediationClient {

    private static final Logger log = LoggerFactory.getLogger(OllamaRemediationClient.class);

    private final OllamaProperties properties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OllamaRemediationClient(OllamaProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getTimeoutMs());
        requestFactory.setReadTimeout(properties.getTimeoutMs());
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Ask the model which allowlisted action best addresses the given root cause and evidence.
     * Returns {@link Optional#empty()} whenever the model should not or cannot be trusted for
     * this call -- the caller must always have a deterministic fallback ready.
     */
    public Optional<AllowlistedAction> suggestAction(String rootCauseSummary, List<String> citedEvidence) {
        if (!properties.isEnabled()) {
            return Optional.empty();
        }

        try {
            OllamaGenerateRequest request = new OllamaGenerateRequest(
                    properties.getModel(), buildPrompt(rootCauseSummary, citedEvidence), false, "json");
            OllamaGenerateResponse response = restClient.post()
                    .uri("/api/generate")
                    .body(request)
                    .retrieve()
                    .body(OllamaGenerateResponse.class);

            if (response == null || response.response() == null || response.response().isBlank()) {
                log.warn("Ollama returned no usable response; falling back to the rule-based remediation generator");
                return Optional.empty();
            }
            return parseAllowlistedAction(response.response());
        } catch (Exception ex) {
            log.warn("Ollama remediation suggestion unavailable ({}); falling back to the rule-based generator",
                    ex.toString());
            return Optional.empty();
        }
    }

    private String buildPrompt(String rootCauseSummary, List<String> citedEvidence) {
        String evidenceBlock = citedEvidence.isEmpty()
                ? "(no additional evidence)"
                : "- " + String.join("\n- ", citedEvidence);

        return """
                You are a remediation assistant for a sovereign-boundary recovery workflow.
                Respond with ONLY one JSON object and nothing else, in exactly this shape:
                {"actionType": "<one of ADD_FALLBACK_ROUTE|ADJUST_HEALTH_CHECK_THRESHOLD|RETRY_WITH_BACKOFF|INCREASE_TIMEOUT_WITHIN_POLICY|NONE_NO_SAFE_FIX>", "description": "<one sentence>", "parameters": {}}

                Root cause:
                %s

                Cited evidence:
                %s

                Only propose a reversible, configuration-level action from the list above. Never propose a
                code change, credential change, or anything that touches the original application. If no
                allowlisted action safely addresses this, respond with NONE_NO_SAFE_FIX.
                """.formatted(rootCauseSummary, evidenceBlock);
    }

    /**
     * The allowlist enforcement point: an unknown or missing {@code actionType} is rejected
     * rather than passed through, however well-formed the rest of the JSON is.
     */
    Optional<AllowlistedAction> parseAllowlistedAction(String rawJson) {
        try {
            JsonNode node = objectMapper.readTree(extractJsonObject(rawJson));
            String actionTypeRaw = node.path("actionType").asText(null);
            String description = node.path("description").asText(null);
            if (actionTypeRaw == null || actionTypeRaw.isBlank() || description == null || description.isBlank()) {
                log.warn("Ollama response was missing actionType/description; falling back to the rule-based generator");
                return Optional.empty();
            }

            AllowlistedActionType type;
            try {
                type = AllowlistedActionType.valueOf(actionTypeRaw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                log.warn("Ollama proposed an action outside the allowlist ('{}'); falling back to the rule-based generator",
                        actionTypeRaw);
                return Optional.empty();
            }

            Map<String, String> parameters = new LinkedHashMap<>();
            JsonNode parametersNode = node.path("parameters");
            if (parametersNode.isObject()) {
                parametersNode.fields().forEachRemaining(entry -> parameters.put(entry.getKey(), entry.getValue().asText()));
            }

            return Optional.of(new AllowlistedAction(type, description.trim(), Map.copyOf(parameters)));
        } catch (Exception ex) {
            log.warn("Could not parse Ollama's remediation response as JSON ({}); falling back to the rule-based generator",
                    ex.toString());
            return Optional.empty();
        }
    }

    /** Small models sometimes wrap JSON in prose or code fences despite instructions; extract the object body. */
    private String extractJsonObject(String rawJson) {
        int start = rawJson.indexOf('{');
        int end = rawJson.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return rawJson.substring(start, end + 1);
        }
        return rawJson;
    }

    private record OllamaGenerateRequest(String model, String prompt, boolean stream, String format) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record OllamaGenerateResponse(String response) {
    }
}
