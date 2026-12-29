package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sovereignrescue.api.Models.Dependency;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Discovery has to work for any application, not just one shaped like the demo.
 *
 * A dependency that is silently dropped is the worst outcome this tool has: the
 * posture looks cleaner than it is, which is the opposite of the product's
 * purpose. These tests pin both directions -- real hosts are surfaced, and
 * ordinary configuration values do not become phantom dependencies.
 */
class ManifestInspectorHostTest {

    private final ManifestInspector inspector = new ManifestInspector(new ObjectMapper());

    private Set<String> endpoints(String... envValues) {
        StringBuilder env = new StringBuilder();
        for (int i = 0; i < envValues.length; i++) {
            env.append("            - name: E").append(i).append('\n')
               .append("              value: \"").append(envValues[i]).append("\"\n");
        }
        String manifest = """
                apiVersion: apps/v1
                kind: Deployment
                metadata:
                  name: probe
                  namespace: probe-ns
                spec:
                  template:
                    spec:
                      containers:
                        - name: c
                          image: registry.example.com/app:1
                          env:
                """ + env;
        return inspector.inspect(manifest, "probe-ns").discovery().dependencies().stream()
                .filter(d -> d.type().equals("endpoint"))
                .map(Dependency::name)
                .collect(Collectors.toSet());
    }

    @Test
    @DisplayName("a bare hostname is discovered, not silently dropped")
    void bareHostname() {
        assertTrue(endpoints("fhir.partner-health.example.org").contains("fhir.partner-health.example.org"));
    }

    @Test
    @DisplayName("host:port is discovered with the port stripped")
    void hostWithPort() {
        Set<String> found = endpoints("id.gov-identity.example.net:8443");
        assertTrue(found.contains("id.gov-identity.example.net"), "expected port-stripped host, got " + found);
    }

    @Test
    @DisplayName("every host in a comma-separated broker list is discovered")
    void brokerList() {
        Set<String> found = endpoints("kafka-1.msg.example.com:9092,kafka-2.msg.example.com:9092");
        assertTrue(found.containsAll(List.of("kafka-1.msg.example.com", "kafka-2.msg.example.com")),
                "expected both brokers, got " + found);
    }

    @Test
    @DisplayName("a scheme URI still resolves, and its credentials are discarded")
    void schemeUriDropsCredentials() {
        Set<String> found = endpoints("https://user:secret@api.example.org/v1/orders?token=abc");
        assertTrue(found.contains("api.example.org"));
        assertTrue(found.stream().noneMatch(h -> h.contains("secret") || h.contains("user")),
                "credentials must never reach the ledger: " + found);
        assertTrue(found.stream().noneMatch(h -> h.contains("token") || h.contains("orders")),
                "paths and query strings must never reach the ledger: " + found);
    }

    @Test
    @DisplayName("a cluster-local DNS name is classified inside the boundary")
    void clusterLocalIsInternal() {
        List<Dependency> deps = inspector.inspect("""
                apiVersion: apps/v1
                kind: Deployment
                metadata:
                  name: probe
                  namespace: probe-ns
                spec:
                  template:
                    spec:
                      containers:
                        - name: c
                          image: registry.example.com/app:1
                          env:
                            - name: CACHE
                              value: "redis.probe-ns.svc.cluster.local:6379"
                """, "probe-ns").discovery().dependencies();
        Dependency redis = deps.stream()
                .filter(d -> d.name().equals("redis.probe-ns.svc.cluster.local"))
                .findFirst().orElseThrow(() -> new AssertionError("cluster DNS name was dropped: " + deps));
        assertTrue(redis.boundary().equals("internal"), "cluster-local DNS should be internal, was " + redis.boundary());
    }

    @Test
    @DisplayName("ordinary configuration values do not become phantom dependencies")
    void nonHostValuesIgnored() {
        Set<String> found = endpoints("true", "INFO", "8080", "7.2.0", "/var/data/archive",
                "Europe/Berlin", "a message with spaces");
        assertTrue(found.isEmpty(), "expected no endpoints, got " + found);
    }

    @Test
    @DisplayName("an IPv4 literal is a real endpoint but a version string is not")
    void ipv4VersusVersion() {
        assertTrue(endpoints("10.24.6.11").contains("10.24.6.11"));
        assertFalse(endpoints("7.2.0").contains("7.2.0"));
    }
}

