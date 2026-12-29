package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class KubectlImportScopeTest {
    @Test void configuredDefaultsUseExpectedPortAndLoopback() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties properties = yaml.getObject();
        assertThat(properties.getProperty("server.port")).isEqualTo("8090");
        assertThat(properties.getProperty("server.address")).isEqualTo("127.0.0.1");
    }

    @Test void existingClusterReferenceSelectsOnlyExactDeploymentAndMatchingServices() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        RescueProperties properties = new RescueProperties();
        properties.setClusterReadEnabled(true);
        List<List<String>> requests = new ArrayList<>();
        JsonNode deployment = mapper.readTree("""
                {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"selected-worker","namespace":"platform-demo"},
                 "spec":{"template":{"metadata":{"labels":{"app":"selected-worker"}},
                         "spec":{"containers":[{"name":"worker","image":"example/selected:1"}]}}}}
                """);
        JsonNode services = mapper.readTree("""
                {"items":[
                  {"apiVersion":"v1","kind":"Service","metadata":{"name":"selected-service"},
                   "spec":{"selector":{"app":"selected-worker"}}},
                  {"apiVersion":"v1","kind":"Service","metadata":{"name":"unrelated-api"},
                   "spec":{"selector":{"app":"platform-api"}}},
                  {"apiVersion":"v1","kind":"Service","metadata":{"name":"unrelated-ui"},
                   "spec":{"selector":{"app":"platform-ui"}}},
                  {"apiVersion":"v1","kind":"Service","metadata":{"name":"selectorless"},
                   "spec":{}}
                ]}
                """);
        KubectlClient client = new KubectlClient(properties, mapper) {
            @Override public JsonNode json(String cluster, String namespace, String... args) {
                assertThat(cluster).isEqualTo("configured-cluster");
                assertThat(namespace).isEqualTo("platform-demo");
                requests.add(List.of(args));
                return args[1].equals("deployment") ? deployment : services;
            }
        };
        var inspection = new ManifestInspector(mapper).inspect(
                client.discover("configured-cluster", "platform-demo", "selected-worker"), "platform-demo");
        assertThat(inspection.selection().deployment()).isEqualTo("selected-worker");
        assertThat(inspection.discovery().dependencies()).extracting(Models.Dependency::name)
                .contains("selected-service", "example/selected:1")
                .doesNotContain("unrelated-api", "unrelated-ui", "selectorless");
        assertThat(requests).containsExactly(
                List.of("get", "deployment", "selected-worker", "-o", "json"),
                List.of("get", "services", "-o", "json"));
        for (String invalid : List.of("deployment/selected-worker", "--all", "selected; echo x", "app=selected", ""))
            assertThatThrownBy(() -> client.discover("configured-cluster", "platform-demo", invalid))
                    .isInstanceOf(ApiException.class);
        assertThat(requests).hasSize(2);
    }
}
