package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class KubectlClient {
    private final RescueProperties properties;
    private final ObjectMapper mapper;
    public KubectlClient(RescueProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }
    public RescueProperties.Cluster cluster(String id, String namespace) {
        if ("static".equals(id)) throw ApiException.bad("static is an offline import sentinel, not a Kubernetes cluster");
        RescueProperties.Cluster cluster = properties.getClusters().stream()
                .filter(c -> Objects.equals(c.id(), id)).findFirst()
                .orElseThrow(() -> ApiException.bad("Unknown clusterId; configure rescue.clusters with allowlisted contexts and namespaces"));
        if (cluster.context() == null || cluster.context().isBlank() || cluster.context().startsWith("-")
                || cluster.namespaces() == null || !cluster.namespaces().contains(namespace))
            throw ApiException.bad("Context or namespace is not allowlisted");
        return cluster;
    }
    public JsonNode json(String clusterId, String namespace, String... args) {
        try { return mapper.readTree(command(clusterId, namespace, args)); }
        catch (IOException e) { throw new ApiException(502, "kubectl returned invalid JSON"); }
    }
    public String command(String clusterId, String namespace, String... args) {
        RescueProperties.Cluster cluster = cluster(clusterId, namespace);
        if (!properties.isClusterReadEnabled() && !properties.isLiveEnabled())
            throw ApiException.blocked("Cluster access disabled; enable rescue.cluster-read-enabled for read-only import");
        List<String> command = new ArrayList<>(List.of(properties.getKubectl(), "--context", cluster.context(),
                "--namespace", namespace, "--request-timeout=" + properties.getCommandTimeoutSeconds() + "s"));
        command.addAll(List.of(args));
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            Process running = process;
            AtomicBoolean exceeded = new AtomicBoolean();
            ExecutorService reader = Executors.newVirtualThreadPerTaskExecutor();
            try {
                Future<byte[]> output = reader.submit(() -> {
                    try (InputStream input = running.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (bytes.size() + count > 2_000_000) {
                                exceeded.set(true);
                                terminate(running);
                                break;
                            }
                            bytes.write(buffer, 0, count);
                        }
                        return bytes.toByteArray();
                    }
                });
                if (!process.waitFor(properties.getCommandTimeoutSeconds() + 2L, TimeUnit.SECONDS)) {
                    terminate(process);
                    throw new ApiException(504, "kubectl timed out; no successful observation is inferred");
                }
                if (exceeded.get()) throw new ApiException(502, "kubectl output exceeded safety limit");
                if (process.exitValue() != 0) throw new ApiException(502, "kubectl command failed; check context, namespace and permissions (output suppressed)");
                return new String(output.get(2, TimeUnit.SECONDS), StandardCharsets.UTF_8).trim();
            } finally {
                // Never wait indefinitely for a credential subprocess holding stdout open.
                terminate(process);
                reader.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "Cluster command interrupted");
        } catch (IOException | ExecutionException | TimeoutException e) {
            throw new ApiException(502, "Unable to execute bounded kubectl command; check server configuration");
        } finally {
            if (process != null) terminate(process);
        }
    }
    private static void terminate(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        if (process.isAlive()) process.destroyForcibly();
    }
    public String discover(String clusterId, String namespace, String reference) {
        if (!properties.isClusterReadEnabled()) throw ApiException.blocked("Cluster import disabled; enable rescue.cluster-read-enabled");
        resourceName(reference);
        JsonNode deployment = json(clusterId, namespace, "get", "deployment", reference, "-o", "json");
        JsonNode services = json(clusterId, namespace, "get", "services", "-o", "json");
        ObjectNode list = mapper.createObjectNode().put("apiVersion", "v1").put("kind", "List");
        ArrayNode items = list.putArray("items");
        items.add(deployment);
        JsonNode labels = deployment.path("spec").path("template").path("metadata").path("labels");
        services.path("items").forEach(service -> {
            JsonNode selector = service.path("spec").path("selector");
            if (selector.isObject() && !selector.isEmpty()) {
                boolean matches = true;
                for (Iterator<Map.Entry<String, JsonNode>> it = selector.fields(); it.hasNext();) {
                    var entry = it.next();
                    if (!entry.getValue().equals(labels.path(entry.getKey()))) matches = false;
                }
                if (matches) items.add(service);
            }
        });
        return list.toString();
    }
    public static void resourceName(String name) {
        if (name == null || !name.matches("[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?"))
            throw ApiException.bad("reference must be an exact Kubernetes Deployment name for cluster imports");
    }
}
