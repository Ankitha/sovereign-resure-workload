package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ApiContractTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private MetadataStore store;
    private Path directory;
    @BeforeEach void setup() throws Exception {
        directory = Path.of("target", "test-data", UUID.randomUUID().toString());
        RescueProperties config = new RescueProperties();
        config.setMetadataPath(directory.resolve("metadata.json").toString());
        store = new MetadataStore(mapper, config);
        KubectlClient kubectl = new KubectlClient(config, mapper);
        WorkloadService service = new WorkloadService(new ManifestInspector(mapper), store, kubectl,
                new LiveRunner(config, kubectl, mapper, store), new AdvisorService(config, mapper),
                new DeterministicAnalyzer());
        mvc = MockMvcBuilders.standaloneSetup(new ApiController(service, store, config))
                .addFilters(new RequestSafetyFilter())
                .setControllerAdvice(new ApiErrors()).setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
    }
    @AfterEach void cleanup() throws Exception { store.close(); MetadataStoreTest.delete(directory); }
    private JsonNode onboard(String name, String source) throws Exception {
        return json(mvc.perform(post("/api/workloads").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", name, "namespace", "lab", "source", source,
                        "manifest", ManifestInspectorTest.deployment(name), "reference", "example/chart@v1"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("UNVALIDATED"))
                .andExpect(jsonPath("$.dependencies").isArray()).andReturn());
    }
    private JsonNode json(MvcResult result) throws Exception { return mapper.readTree(result.getResponse().getContentAsString()); }
    @Test void exactContractSimulationProvenancePersistenceAndIsolation() throws Exception {
        mvc.perform(get("/api/clusters")).andExpect(status().isOk()).andExpect(content().json("[]"))
                .andExpect(header().exists("X-Configuration-Guidance"));
        JsonNode workload = onboard("astral-ledger", "helm");
        String id = workload.path("id").asText();
        JsonNode second = onboard("mail-dispatch", "git");
        JsonNode run = json(mvc.perform(post("/api/workloads/" + id + "/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"simulation\",\"approved\":false}")).andExpect(status().isOk()).andReturn());
        assertThat(run.path("status").asText()).isEqualTo("SIMULATED");
        assertThat(run.path("scores").path("before").path("confidence").asInt()).isLessThanOrEqualTo(50);
        assertThat(run.path("scores").path("after").path("confidence").asInt()).isLessThanOrEqualTo(70);
        assertThat(run.path("scores").path("retest").isNull()).isTrue();
        assertThat(run.path("advisor").isNull()).isTrue();
        String runId = run.path("id").asText();
        mvc.perform(get("/api/workloads")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("SIMULATED"))
                .andExpect(jsonPath("$[1].status").value("UNVALIDATED"));
        mvc.perform(get("/api/workloads/" + second.path("id").asText() + "/runs/" + runId)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").isString());
        mvc.perform(get("/api/workloads/" + id + "/runs")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(runId));
        String route = "/api/workloads/" + id + "/runs/" + runId;
        mvc.perform(post(route + "/advisor")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").isString());
        assertThat(store.run(id, runId).events).anyMatch(e -> e.message().equals("Advisor request started"))
                .anyMatch(e -> e.message().equals("Advisor request failed"));
        assertThat(store.run(id, runId).phase).isEqualTo("COMPLETE");
        mvc.perform(post(route + "/retest").contentType(MediaType.APPLICATION_JSON).content("{\"approved\":false}"))
                .andExpect(status().isForbidden());
        JsonNode retest = json(mvc.perform(post(route + "/retest").contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(retest.path("scores").path("retest")).isEqualTo(run.path("scores").path("after"));
        String persisted = Files.readString(directory.resolve("metadata.json"));
        assertThat(persisted).contains("astral-ledger", "mail-dispatch").doesNotContain("SUPER_SECRET_PASSWORD", "NEVER_STORE_THIS_PASSWORD", "HIDDEN_TOKEN");
    }
    @Test void errorsAreJsonAndLiveNeverExecutesByDefault() throws Exception {
        String id = onboard("neutral-worker", "yaml").path("id").asText();
        String route = "/api/workloads/" + id + "/runs";
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"live\",\"approved\":false}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").isString());
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"live\",\"approved\":true}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").isString());
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"invalid\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        mvc.perform(post("/api/workloads").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        mvc.perform(post("/api/workloads").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        mvc.perform(get("/api/absent")).andExpect(status().isNotFound()).andExpect(jsonPath("$.message").isString());
        assertThat(store.runs(id)).isEmpty();
    }
    @Test void discoveryDoesNotPersistAndClusterReadsAreExplicitlyDisabled() throws Exception {
        mvc.perform(post("/api/discovery").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                Map.of("name", "dry-import", "namespace", "lab", "source", "yaml", "manifest", ManifestInspectorTest.deployment("dry-import")))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dependencies").isArray()).andExpect(jsonPath("$.warnings").isArray());
        assertThat(store.workloads()).isEmpty();
        mvc.perform(post("/api/discovery").contentType(MediaType.APPLICATION_JSON).content(
                "{\"name\":\"cluster-import\",\"namespace\":\"lab\",\"source\":\"cluster\",\"reference\":\"exact-name\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Cluster import disabled; enable rescue.cluster-read-enabled"));
    }
    @Test void oversizedRequestsAreBoundedAndReturnJson() throws Exception {
        mvc.perform(post("/api/workloads").contentType(MediaType.APPLICATION_JSON).content("x".repeat(2_000_001)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.message").isString());
    }
    @Test void dashboardSourceLabelsAndStaticClusterSupportOfflineImports() throws Exception {
        for (String source : List.of("Deployment YAML", "Helm Chart", "Git Repo")) {
            JsonNode workload = json(mvc.perform(post("/api/workloads").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(Map.of("name", "dashboard-import", "namespace", "lab",
                            "source", source, "clusterId", "static", "reference", "example/provenance@v1",
                            "manifest", ManifestInspectorTest.deployment("dashboard-import")))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.source").value(source))
                    .andExpect(jsonPath("$.clusterId").value("static")).andReturn());
            for (JsonNode dependency : workload.path("dependencies"))
                assertThat(dependency.path("id").asText()).matches("[0-9a-f]{16}")
                        .isNotIn("application", "boundary");
            mvc.perform(post("/api/workloads/" + workload.path("id").asText() + "/runs")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"simulation\",\"approved\":false}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SIMULATED"));
            mvc.perform(post("/api/discovery").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(Map.of("name", "dashboard-import", "namespace", "lab",
                            "source", source, "clusterId", "static", "reference", "example/provenance@v1",
                            "manifest", ManifestInspectorTest.deployment("dashboard-import")))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.dependencies").isArray());
        }
        mvc.perform(post("/api/discovery").contentType(MediaType.APPLICATION_JSON).content(
                "{\"name\":\"live-import\",\"namespace\":\"lab\",\"source\":\"Existing Cluster Objects\",\"clusterId\":\"static\",\"reference\":\"exact-name\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        mvc.perform(post("/api/discovery").contentType(MediaType.APPLICATION_JSON).content(
                "{\"name\":\"live-import\",\"namespace\":\"lab\",\"source\":\"Existing Cluster Objects\",\"reference\":\"exact-name\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Cluster import disabled; enable rescue.cluster-read-enabled"));
    }
}
