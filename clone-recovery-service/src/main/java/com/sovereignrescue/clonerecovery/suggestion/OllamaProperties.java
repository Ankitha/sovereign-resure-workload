package com.sovereignrescue.clonerecovery.suggestion;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration for the optional, locally-hosted SLM (small language model) consulted by
 * {@link OllamaRemediationClient} when proposing a remediation action.
 *
 * <p>Disabled by default: the deterministic, rule-based generator in {@link
 * com.sovereignrescue.clonerecovery.suggestion.AiSuggestionService} is always available and is
 * used whenever this is disabled, unreachable, or returns anything outside the allowlist.
 */
@Component
@ConfigurationProperties(prefix = "clone-recovery.remediation.ollama")
public class OllamaProperties {

    /** Whether to consult the model at all. Off by default so no network call is ever made unless opted in. */
    private boolean enabled = false;

    /** Base URL of the Ollama server, typically the Docker container started via {@code docker-compose.yml}. */
    private String baseUrl = "http://localhost:11434";

    /** Small local model to use, e.g. a quantized 3-4B parameter model suited for CPU inference. */
    private String model = "phi3:mini";

    private int timeoutMs = 15000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
}
