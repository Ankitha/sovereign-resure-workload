package com.sovereignrescue.orders;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the additional disruption-showcase surface: full order CRUD, the
 * identity/secret/rebuild recovery endpoints, and the local disruption-override
 * API that lets every failure scenario be demonstrated over plain HTTP.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "BACKUP_PATH=target/test-backups")
class DisruptionScenarioApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void ordersSupportFullCrud() throws Exception {
        String createResponse = mockMvc.perform(post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customer\":\"initech\",\"item\":\"stapler\",\"quantity\":2}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) com.jayway.jsonpath.JsonPath.read(createResponse, "$.id")).longValue();

        mockMvc.perform(put("/orders/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customer\":\"initech\",\"item\":\"red-stapler\",\"quantity\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item").value("red-stapler"));

        mockMvc.perform(delete("/orders/" + id)).andExpect(status().isNoContent());
        mockMvc.perform(get("/orders/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(delete("/orders/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void rebuildEndpointReportsViability() throws Exception {
        mockMvc.perform(get("/recovery/rebuild"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requirementId").value("REBUILD-VIABILITY-01"))
                .andExpect(jsonPath("$.viable").exists())
                .andExpect(jsonPath("$.blockedBy").isArray());
    }

    @Test
    void rolloutIsBlockedWhenIdentityProviderIsSimulatedUnreachable() throws Exception {
        mockMvc.perform(post("/admin/disruption-overrides/identity-provider")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reachable\":false,\"observation\":\"simulated-rbac-revoked\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/recovery/rollout"))
                .andExpect(status().is5xxServerError())
                .andExpect(jsonPath("$.requirementId").value("OPERATOR-IDENTITY-01"))
                .andExpect(jsonPath("$.result").value("fail"))
                .andExpect(jsonPath("$.identityProviderReachable").value(false));

        mockMvc.perform(get("/dependencies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dependencies[?(@.dependencyId=='identity-provider')].observation")
                        .value(org.hamcrest.Matchers.contains("simulated:simulated-rbac-revoked")));

        mockMvc.perform(delete("/admin/disruption-overrides/identity-provider"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cleared").value(true));

        mockMvc.perform(post("/recovery/rollout"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("pass"));
    }

    @Test
    void secretsEndpointFailsWhenSecretStoreIsSimulatedUnreachable() throws Exception {
        mockMvc.perform(post("/admin/disruption-overrides/secret-store")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reachable\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/recovery/secrets"))
                .andExpect(status().is5xxServerError())
                .andExpect(jsonPath("$.requirementId").value("SECRET-ROTATION-01"))
                .andExpect(jsonPath("$.canReadRuntimeSecret").value(false));

        mockMvc.perform(delete("/admin/disruption-overrides")).andExpect(status().isOk());

        mockMvc.perform(get("/recovery/secrets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("pass"));
    }

    @Test
    void disruptionOverrideMakesReadinessReflectTheSimulatedDisruption() throws Exception {
        // identity-provider has no configured fallback and is critical-for
        // "run", so an unreachable override here is guaranteed to show up as
        // a hard readiness blocker (primary-database has a backup-store
        // fallback declared, so it would never trip this check).
        mockMvc.perform(post("/admin/disruption-overrides/identity-provider")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reachable\":false,\"observation\":\"simulated-outage\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.sovereignBoundary.details.runBlockedBy")
                        .value(org.hamcrest.Matchers.hasItem("identity-provider")));

        mockMvc.perform(delete("/admin/disruption-overrides")).andExpect(status().isOk());
    }

    @Test
    void backupThenRestoreRoundTripsCleanly() throws Exception {
        mockMvc.perform(post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customer\":\"acme\",\"item\":\"anvil\",\"quantity\":1}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/recovery/backup")).andExpect(status().isOk());

        mockMvc.perform(post("/recovery/restore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requirementId").value("DATA-RESIDENCY-01"))
                .andExpect(jsonPath("$.result").value("pass"));
    }
}
