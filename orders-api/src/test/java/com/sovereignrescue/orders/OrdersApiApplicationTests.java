package com.sovereignrescue.orders;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrdersApiApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void contextLoadsAndCriticalJourneyWorks() throws Exception {
        mockMvc.perform(post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customer\":\"contoso\",\"item\":\"widget\",\"quantity\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.boundaryId").exists());

        mockMvc.perform(get("/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.customer=='contoso')]").exists());
    }

    @Test
    void boundaryEndpointDeclaresEveryDependency() throws Exception {
        mockMvc.perform(get("/boundary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.declaredDependencies").isArray())
                .andExpect(jsonPath("$.declaredDependencies[?(@.id=='container-registry')]").exists())
                .andExpect(jsonPath("$.declaredDependencies[?(@.id=='primary-database')]").exists());
    }

    @Test
    void dependenciesEndpointReportsJobViability() throws Exception {
        mockMvc.perform(get("/dependencies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobViability.run").exists())
                .andExpect(jsonPath("$.jobViability.rebuild").exists())
                .andExpect(jsonPath("$.jobViability.recover").exists())
                .andExpect(jsonPath("$.jobViability.observe").exists())
                .andExpect(jsonPath("$.evidence").isArray());
    }

    @Test
    void residencyIsCleanForLocallyCreatedOrders() throws Exception {
        mockMvc.perform(post("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customer\":\"fabrikam\",\"item\":\"gadget\",\"quantity\":1}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/recovery/residency"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.foreignBoundaryRows").value(0))
                .andExpect(jsonPath("$.result").value("pass"));
    }

    @Test
    void provenanceFailsWhenImageIsNotFromAnApprovedRegistry() throws Exception {
        mockMvc.perform(get("/recovery/provenance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requirementId").value("ARTIFACT-LOCAL-01"))
                .andExpect(jsonPath("$.imageSourceIsApprovedLocal").value(false));
    }

    @Test
    void livenessAndReadinessProbesAreExposed() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }
}
