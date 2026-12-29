package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import java.net.URI;
import java.util.*;
import static com.sovereignrescue.api.Models.*;

@Component
public class ManifestInspector {
    private final ObjectMapper mapper;
    public ManifestInspector(ObjectMapper mapper) { this.mapper = mapper; }

    public Inspection inspect(String manifest, String namespace) {
        if (manifest == null || manifest.isBlank()) throw ApiException.bad("Supply rendered YAML in manifest; server file/URL reads and Helm/Git execution are not supported");
        if (manifest.length() > 1_000_000) throw ApiException.bad("Manifest exceeds 1 MB");
        List<JsonNode> objects = new ArrayList<>();
        try {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setMaxAliasesForCollections(0);
            options.setNestingDepthLimit(40);
            options.setCodePointLimit(1_000_000);
            for (Object document : new Yaml(new SafeConstructor(options)).loadAll(manifest)) {
                if (document != null) flatten(mapper.valueToTree(document), objects, 0);
            }
        } catch (Exception e) {
            throw ApiException.bad("Invalid or unsafe rendered Kubernetes YAML; check structure, duplicate keys, tags and aliases");
        }
        if (objects.isEmpty()) throw ApiException.bad("Manifest contains no Kubernetes objects");
        return inspectObjects(objects, namespace);
    }

    private void flatten(JsonNode node, List<JsonNode> objects, int depth) {
        if (depth > 20 || objects.size() >= 500) throw ApiException.bad("Too many objects or nested Lists");
        if (!node.isObject() || node.path("kind").asText().isBlank())
            throw ApiException.bad("Each document must be a Kubernetes object");
        if (node.path("kind").asText().equals("List") || node.path("kind").asText().endsWith("List") && node.has("items")) {
            if (!node.path("items").isArray()) throw ApiException.bad("List items must be an array");
            node.path("items").forEach(item -> flatten(item, objects, depth + 1));
        } else objects.add(node);
    }

    private Inspection inspectObjects(List<JsonNode> objects, String namespace) {
        Map<String, Dependency> dependencies = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>(List.of(
                "Declarations are not observed availability, residency, backup verification or recovery proof.",
                "Secret values, ConfigMap data, annotations and literal environment values are never stored.",
                "Internal means a declared cluster-local reference, not verified sovereign residency; unresolved dependencies remain unknown."));
        Set<String> services = new HashSet<>();
        List<JsonNode> selected = new ArrayList<>();
        List<JsonNode> deployments = new ArrayList<>();
        for (JsonNode object : objects) {
            String kind = object.path("kind").asText();
            String name = object.path("metadata").path("name").asText();
            if (name.isBlank()) throw ApiException.bad("Every object requires metadata.name");
            String ns = object.path("metadata").path("namespace").asText(namespace);
            if (!ns.equals(namespace)) {
                warnings.add("Excluded " + kind + " " + safeName(name) + " from another namespace");
                continue;
            }
            selected.add(object);
            if (kind.equals("Service")) services.add(name);
            if (kind.equals("Deployment")) deployments.add(object);
        }
        for (JsonNode object : selected) {
            String kind = object.path("kind").asText();
            String name = safeName(object.path("metadata").path("name").asText());
            JsonNode spec = object.path("spec");
            switch (kind) {
                case "Service" -> {
                    String type = spec.path("type").asText("ClusterIP");
                    String boundary = type.equals("ExternalName") ? "external" : "internal";
                    add(dependencies, name, "service", boundary, true, "Declared " + type + "; reachability unverified");
                    if (type.equals("ExternalName")) endpoint(dependencies, spec.path("externalName").asText(), services, namespace);
                    if (type.equals("LoadBalancer") || type.equals("NodePort"))
                        add(dependencies, name + "-exposure", "endpoint", "unknown", true, "Externally exposable service; actual routing and boundary unverified");
                    spec.path("externalIPs").forEach(ip -> endpoint(dependencies, ip.asText(), services, namespace));
                }
                case "PersistentVolumeClaim" -> add(dependencies, name, "pvc", "unknown", true,
                        "Storage class " + safeName(spec.path("storageClassName").asText("unspecified")) + "; data residency and RPO unverified");
                case "PersistentVolume" -> warnings.add("Cluster-scoped volume declaration excluded from namespace recovery actions");
                case "Secret" -> add(dependencies, name, "secret", "internal", true, "Secret reference only; values discarded and existence unverified");
                case "ConfigMap" -> add(dependencies, name, "configmap", "internal", false, "Configuration object reference; data discarded");
                case "Role", "ClusterRole", "RoleBinding", "ClusterRoleBinding", "ServiceAccount" ->
                    add(dependencies, name, "rbac", kind.startsWith("Cluster") ? "unknown" : "internal", true,
                            kind + " declaration; effective authorization unverified"
                            + (object.has("roleRef") ? "; role " + safeName(object.path("roleRef").path("name").asText()) : ""));
                case "NetworkPolicy" -> add(dependencies, name, "network-policy", "unknown", true, "Policy declaration only; enforcement and egress not tested");
                case "Ingress" -> {
                    spec.path("rules").forEach(rule -> endpoint(dependencies, rule.path("host").asText(), services, namespace));
                    spec.path("tls").forEach(tls -> addRef(dependencies, tls.path("secretName").asText(), "secret"));
                }
                case "Endpoints" -> object.path("subsets").forEach(subset ->
                        subset.path("addresses").forEach(address -> endpoint(dependencies, address.path("ip").asText(), services, namespace)));
                case "EndpointSlice" -> object.path("endpoints").forEach(ep ->
                        ep.path("addresses").forEach(address -> endpoint(dependencies, address.asText(), services, namespace)));
                default -> { }
            }
            if (!kind.equals("Secret") && !kind.equals("ConfigMap")) walk(spec, dependencies, services, namespace, "");
        }
        if (selected.isEmpty()) warnings.add("No objects in selected namespace");
        Selection selection = null;
        if (deployments.size() == 1) {
            JsonNode deployment = deployments.getFirst();
            List<String> containers = new ArrayList<>();
            deployment.path("spec").path("template").path("spec").path("containers")
                    .forEach(c -> containers.add(c.path("name").asText()));
            selection = new Selection(deployment.path("metadata").path("name").asText(), containers);
        } else warnings.add("Live execution requires exactly one selected Deployment; import a narrower rendered manifest");
        warnings.add("Application-level health, data integrity, RTO and RPO require additional tests beyond pod readiness");
        return new Inspection(new Discovery(List.copyOf(dependencies.values()), List.copyOf(warnings)), selection);
    }

    private void walk(JsonNode node, Map<String, Dependency> deps, Set<String> services, String namespace, String parent) {
        if (node.isArray()) { node.forEach(n -> walk(n, deps, services, namespace, parent)); return; }
        if (!node.isObject()) return;
        node.fields().forEachRemaining(field -> {
            String key = field.getKey();
            JsonNode value = field.getValue();
            switch (key) {
                case "data", "stringData", "annotations", "command", "args" -> { return; }
                case "image" -> {
                    String image = value.asText();
                    if (!image.matches("[A-Za-z0-9._:/@-]{1,500}")) {
                        add(deps, "unparseable-image", "image", "unknown", true, "Image omitted: invalid image-reference syntax");
                    } else add(deps, image, "image", "unknown", true, "Registry locality, availability and local recovery mapping unverified");
                }
                case "secretKeyRef", "secretRef", "configMapKeyRef", "configMapRef" ->
                        addRef(deps, value.path("name").asText(), key.startsWith("secret") ? "secret" : "configmap");
                case "secretName" -> addRef(deps, value.asText(), "secret");
                case "imagePullSecrets" -> value.forEach(n -> addRef(deps, n.path("name").asText(), "secret"));
                case "persistentVolumeClaim" -> addRef(deps, value.path("claimName").asText(), "pvc");
                case "configMap" -> addRef(deps, value.path("name").asText(), "configmap");
                case "serviceAccountName" -> addRef(deps, value.asText(), "rbac");
                case "value" -> {
                    // Extract only hostnames, never credentials, query strings, paths, or the literal.
                    if (parent.equals("env") && value.isTextual()) hostsFrom(value.asText(), deps, services, namespace);
                    return;
                }
                case "host" -> { if (value.isTextual()) hostsFrom(value.asText(), deps, services, namespace); }
                case "service" -> { if (value.has("name")) addRef(deps, value.path("name").asText(), "service"); }
                default -> { }
            }
            walk(value, deps, services, namespace, key);
        });
    }

    /**
     * Pull every host-like token out of one configuration value.
     *
     * Real manifests almost never write a full URI. They write a bare hostname,
     * a host:port, or a comma-separated broker list. Extracting only from
     * URI.getHost() silently dropped all of those, and a silently dropped
     * dependency is the worst failure this tool has: it inflates the sovereignty
     * posture by hiding exactly the external dependency the product exists to
     * surface. Missing one is far more costly than carrying an extra unknown,
     * so this errs toward reporting and lets validation disprove it.
     */
    private void hostsFrom(String raw, Map<String, Dependency> deps, Set<String> services, String namespace) {
        if (raw == null || raw.isBlank() || raw.length() > 2000) return;
        for (String token : raw.split("[,;\\s]+")) {
            String host = normaliseHost(token);
            if (host != null) endpoint(deps, host, services, namespace);
        }
    }

    /** Reduce one token to a hostname, or null when it is not host-like. */
    private String normaliseHost(String token) {
        String candidate = token.trim();
        if (candidate.isEmpty() || candidate.length() > 512) return null;

        if (candidate.contains("://")) {
            try {
                // getHost() also discards any user:password@ prefix for us.
                String host = URI.create(candidate).getHost();
                return host != null && host.matches(HOST) ? host : null;
            } catch (IllegalArgumentException ignored) { return null; }
        }
        // Never let a credential-bearing or path-bearing literal through.
        if (candidate.indexOf('@') >= 0 || candidate.indexOf('/') >= 0 || candidate.indexOf('?') >= 0) return null;
        candidate = candidate.replaceFirst(":\\d{1,5}$", "");
        if (!candidate.matches(HOST)) return null;
        // A single label ("true", "redis", "INFO") is ambiguous, and in-cluster
        // services are already discovered from their Service objects.
        if (candidate.indexOf('.') < 0) return null;
        // All-numeric dotted values are versions unless they are a valid IPv4.
        if (candidate.matches("[0-9.]+")) return candidate.matches(IPV4) ? candidate : null;
        return candidate;
    }

    private static final String HOST = "[A-Za-z0-9*]([A-Za-z0-9._*-]{0,251}[A-Za-z0-9])?";
    private static final String IPV4 = "((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";

    private void endpoint(Map<String, Dependency> deps, String host, Set<String> services, String namespace) {
        if (host == null || !host.matches("[a-zA-Z0-9.*:_-]{1,253}")) return;
        boolean internal = services.contains(host) || host.endsWith("." + namespace + ".svc")
                || host.endsWith(".svc.cluster.local");
        // A non-cluster host could be private DNS: do not infer external solely from a dotted hostname.
        add(deps, host, "endpoint", internal ? "internal" : "unknown", true,
                internal ? "Cluster service DNS reference; reachability unverified" : "Referenced network host; ownership, routing and residency unknown");
    }
    private void addRef(Map<String, Dependency> deps, String name, String type) {
        if (!name.isBlank()) add(deps, safeName(name), type, type.equals("pvc") ? "unknown" : "internal", true,
                "Referenced object; existence, permissions and availability unverified");
    }
    private void add(Map<String, Dependency> deps, String name, String type, String boundary, boolean critical, String detail) {
        String id = EvidenceSupport.hash(type + ":" + name).substring(7, 23);
        deps.putIfAbsent(id, new Dependency(id, name, type, boundary, critical, detail));
    }
    private String safeName(String value) {
        return value.matches("[A-Za-z0-9._:/-]{1,253}") ? value : "[invalid-name]";
    }
}
