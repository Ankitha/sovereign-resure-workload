package com.sovereignrescue.api;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"rescue.live-enabled=false", "rescue.cluster-read-enabled=false", "rescue.ollama-url="})
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApplicationStartupTest {
    private static final Path DIRECTORY = Path.of("target", "test-data", UUID.randomUUID().toString());
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry registry) {
        registry.add("rescue.metadata-path", () -> DIRECTORY.resolve("metadata.json").toString());
    }
    @Autowired TestRestTemplate http;
    @Autowired MetadataStore store;
    @Test void independentApplicationStartsAndServesActualHttp() {
        var clusters = http.getForEntity("/api/clusters", String.class);
        assertThat(clusters.getStatusCode().value()).isEqualTo(200);
        assertThat(clusters.getBody()).isEqualTo("[]");
        assertThat(clusters.getHeaders().getFirst("X-Configuration-Guidance")).contains("No clusters configured");
        var missing = http.getForEntity("/api/not-a-route", String.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(missing.getBody()).isEqualTo("{\"message\":\"API route not found\"}");
    }
    @AfterAll void cleanup() throws Exception { store.close(); MetadataStoreTest.delete(DIRECTORY); }
}
