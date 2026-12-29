package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static com.sovereignrescue.api.Models.*;
import static org.assertj.core.api.Assertions.*;

class AdvisorServiceTest {
    @Test void localOllamaRequiresActualEvidenceCitationsAndNeverChangesScores() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        RescueProperties config = new RescueProperties();
        Run run = new Run(); run.id = "run";
        run.evidence.add(EvidenceSupport.evidence(run, "continuity", "Hypothetical startup failure", "FAIL", "simulation", 60,
                "RAW_NOT_SENT_TO_MODEL"));
        AtomicReference<String> reference = new AtomicReference<>(run.evidence.getFirst().id());
        AtomicReference<String> received = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/generate", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Advisor response = new Advisor("fake-source-is-overridden", "Startup dependency hypothesis",
                    List.of("Upstream may be unavailable"), "Potential deployment delay", List.of("Review local image mapping"),
                    List.of(reference.get()), List.of("Approve a scoped live test"), "Unquantified until tested");
            byte[] bytes = mapper.writeValueAsBytes(Map.of("response", mapper.writeValueAsString(response)));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            config.setOllamaUrl("http://127.0.0.1:" + server.getAddress().getPort());
            AdvisorService advisor = new AdvisorService(config, mapper);
            Scores before = run.scores;
            assertThat(advisor.advise(run).source()).isEqualTo("ollama");
            assertThat(received.get()).contains(run.evidence.getFirst().id(), "simulation", "expiresAt")
                    .doesNotContain("RAW_NOT_SENT_TO_MODEL");
            assertThat(run.scores).isEqualTo(before);
            reference.set("invented-evidence-id");
            assertThatThrownBy(() -> advisor.advise(run)).isInstanceOf(ApiException.class).hasMessageContaining("uncited");
        } finally { server.stop(0); }
    }
    @Test void noExternalUploadOrFakeAiFallback() {
        RescueProperties config = new RescueProperties();
        AdvisorService advisor = new AdvisorService(config, new ObjectMapper());
        assertThatThrownBy(() -> advisor.advise(new Run())).isInstanceOf(ApiException.class).hasMessageContaining("No AI fallback");
        config.setOllamaUrl("https://third-party.example");
        assertThatThrownBy(() -> advisor.advise(new Run())).isInstanceOf(ApiException.class).hasMessageContaining("not uploaded externally");
    }
}
