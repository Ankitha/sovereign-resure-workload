package com.sovereignrescue.clonerecovery.capture;

import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.DependencySpec;
import io.github.sovereignrescue.model.Domain.BoundaryLocation;
import io.github.sovereignrescue.model.Domain.Criticality;
import io.github.sovereignrescue.model.Domain.NodeType;
import io.github.sovereignrescue.model.Domain.RecoveryPhase;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Stage 1: capture the original application, read-only.
 *
 * <p>Reads the plain Kubernetes manifests the application is already deployed from (this
 * service never connects to a live cluster and never mutates anything) and turns them into an
 * {@link ApplicationSnapshot}: the exact image reference, a content hash of its configuration,
 * the set of secret <em>names</em> it relies on (never values), and a dependency list expressed
 * with the same {@code NodeType}/{@code BoundaryLocation} vocabulary
 * {@code scenario-engine} uses, so it can be turned straight into a dependency graph later
 * without a second, lossy translation.
 */
@Service
public class CaptureService {

    public ApplicationSnapshot captureFromManifests(Path manifestDir, String applicationId) {
        try {
            List<Map<String, Object>> documents = loadYamlDocuments(manifestDir);
            Map<String, Object> deployment = findDocument(documents, "Deployment");
            Map<String, Object> configMap = findDocument(documents, "ConfigMap");
            Map<String, Object> secret = findDocument(documents, "Secret");

            String imageReference = extractImageReference(deployment);
            Map<String, String> configData = extractStringMap(configMap, "data");
            Map<String, String> secretData = extractStringMap(secret, "stringData");
            Map<String, String> annotations = extractAnnotations(deployment);

            String configHash = sha256(canonicalize(configData));

            List<DependencySpec> dependencies = buildDependencies(configData);
            Set<String> secretNames = new LinkedHashSet<>(secretData.keySet());

            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("rtoSeconds", configData.getOrDefault("RTO_SECONDS",
                    annotations.getOrDefault("sovereignrescue.io/rto-seconds", "300")));
            metadata.put("operatorServiceAccount", configData.getOrDefault("OPERATOR_SERVICE_ACCOUNT", ""));
            metadata.put("approvedRegistryHosts", configData.getOrDefault("APPROVED_REGISTRY_HOSTS", ""));
            metadata.put("sovereignBoundaryId", configData.getOrDefault("SOVEREIGN_BOUNDARY_ID", ""));

            return new ApplicationSnapshot(applicationId, imageReference, imageDigestOf(imageReference),
                    configHash, Instant.now(), dependencies, secretNames, metadata);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to capture application manifests from " + manifestDir, e);
        }
    }

    private List<DependencySpec> buildDependencies(Map<String, String> config) {
        List<DependencySpec> deps = new ArrayList<>();
        deps.add(dependency(config, "artifact-registry", "REGISTRY", NodeType.ARTIFACT_REGISTRY,
                Criticality.HIGH, Set.of(RecoveryPhase.REBUILD, RecoveryPhase.PATCH), null));
        deps.add(dependency(config, "package-feed", "PACKAGE_FEED", NodeType.PACKAGE_FEED,
                Criticality.MEDIUM, Set.of(RecoveryPhase.REBUILD, RecoveryPhase.PATCH), null));
        deps.add(dependency(config, "identity-provider", "IDENTITY", NodeType.IDENTITY,
                Criticality.HIGH, Set.of(RecoveryPhase.RUN, RecoveryPhase.RECOVER), null));
        deps.add(dependency(config, "telemetry", "TELEMETRY", NodeType.MONITORING,
                Criticality.LOW, Set.of(RecoveryPhase.OBSERVE), null));
        deps.add(dependency(config, "primary-database", "DATABASE", NodeType.DATASTORE,
                Criticality.CRITICAL, Set.of(RecoveryPhase.RUN, RecoveryPhase.RECOVER), "backup-store"));
        deps.add(dependency(config, "backup-store", "BACKUP", NodeType.BACKUP,
                Criticality.HIGH, Set.of(RecoveryPhase.RECOVER), null));
        deps.add(dependency(config, "secret-store", "SECRET_STORE", NodeType.SECRET_KEY,
                Criticality.HIGH, Set.of(RecoveryPhase.RUN), null));
        return deps;
    }

    private DependencySpec dependency(Map<String, String> config, String id, String prefix, NodeType type,
                                       Criticality criticality, Set<RecoveryPhase> criticalPhases, String fallbackId) {
        String location = config.getOrDefault(prefix + "_LOCATION", "sovereign");
        BoundaryLocation boundary = "external".equalsIgnoreCase(location)
                ? BoundaryLocation.EXTERNAL : BoundaryLocation.INTERNAL;
        String endpoint = config.get(prefix + "_ENDPOINT");
        String configuredFallback = config.get(prefix + "_FALLBACK");
        String effectiveFallback = fallbackId != null ? fallbackId
                : (configuredFallback == null || configuredFallback.isBlank() ? null : configuredFallback);
        return new DependencySpec(id, id, type, boundary, criticality, true, effectiveFallback, criticalPhases, endpoint);
    }

    private List<Map<String, Object>> loadYamlDocuments(Path manifestDir) throws IOException {
        List<Map<String, Object>> documents = new ArrayList<>();
        Yaml yaml = new Yaml();
        try (var stream = Files.list(manifestDir)) {
            for (Path file : stream.sorted().toList()) {
                if (!file.getFileName().toString().endsWith(".yaml") && !file.getFileName().toString().endsWith(".yml")) {
                    continue;
                }
                try (InputStream in = Files.newInputStream(file)) {
                    for (Object doc : yaml.loadAll(in)) {
                        if (doc instanceof Map<?, ?> map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> typed = (Map<String, Object>) map;
                            documents.add(typed);
                        }
                    }
                }
            }
        }
        return documents;
    }

    private Map<String, Object> findDocument(List<Map<String, Object>> documents, String kind) {
        for (Map<String, Object> doc : documents) {
            if (kind.equals(doc.get("kind"))) {
                return doc;
            }
        }
        throw new IllegalStateException("No manifest of kind " + kind + " found");
    }

    @SuppressWarnings("unchecked")
    private String extractImageReference(Map<String, Object> deployment) {
        Map<String, Object> spec = (Map<String, Object>) deployment.get("spec");
        Map<String, Object> template = (Map<String, Object>) spec.get("template");
        Map<String, Object> templateSpec = (Map<String, Object>) template.get("spec");
        List<Map<String, Object>> containers = (List<Map<String, Object>>) templateSpec.get("containers");
        return String.valueOf(containers.get(0).get("image"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> extractAnnotations(Map<String, Object> deployment) {
        Map<String, Object> metadata = (Map<String, Object>) deployment.get("metadata");
        Object annotations = metadata == null ? null : metadata.get("annotations");
        return annotations instanceof Map<?, ?> map ? toStringMap((Map<String, Object>) map) : Map.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> extractStringMap(Map<String, Object> document, String field) {
        if (document == null) {
            return Map.of();
        }
        Object value = document.get(field);
        return value instanceof Map<?, ?> map ? toStringMap((Map<String, Object>) map) : Map.of();
    }

    private Map<String, String> toStringMap(Map<String, Object> map) {
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(k, v == null ? "" : String.valueOf(v)));
        return result;
    }

    private String canonicalize(Map<String, String> config) {
        return new TreeMap<>(config).toString();
    }

    /**
     * A demo-friendly stand-in for a real image digest lookup (e.g. against a registry API).
     * Deterministic and offline: the digest is derived from the reference itself so repeated
     * captures of the same image reference always agree.
     */
    private String imageDigestOf(String imageReference) {
        return "sha256:" + sha256(imageReference);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
