package io.github.sovereignrescue.execution;

import io.github.sovereignrescue.model.Domain.*;
import io.kubernetes.client.openapi.models.V1NetworkPolicy;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class KubernetesScenarioActionAdapter implements ScenarioActionAdapter {
    public static final String SUBSCRIPTION_ID = "04ca2a8f-1dc9-41de-8903-57451cbefe1a";
    public static final String TENANT_ID = "f6b400d5-f556-4354-8edd-a59113ba5df3";
    public static final String CLUSTER_RESOURCE_ID =
            "/subscriptions/" + SUBSCRIPTION_ID
                    + "/resourceGroups/rg-sovereign-rescue/providers/Microsoft.ContainerService"
                    + "/managedClusters/aks-sr-recovery";
    public static final String NAMESPACE = "sr-recovery";
    public static final String API_SERVER_HOST =
            "aks-sr-recovery-dns-krd6chd9.hcp.swedencentral.azmk8s.io";
    private static final Map<String, String> REQUIRED_NAMESPACE_LABELS = Map.of(
            "sovereignrescue.io/environment", "recovery",
            "sovereignrescue.io/subscription-id", SUBSCRIPTION_ID,
            "sovereignrescue.io/cluster-name", "aks-sr-recovery");
    public static final String ENVIRONMENT = CLUSTER_RESOURCE_ID + "#" + NAMESPACE;

    private static final int MAX_REPLICAS = 20;
    private static final Pattern RESOURCE_NAME =
            Pattern.compile("[a-z0-9]([-a-z0-9.]*[a-z0-9])?");
    private static final Set<ActionType> ACTIONS = Set.of(
            ActionType.KUBERNETES_POD_DELETE,
            ActionType.KUBERNETES_DEPLOYMENT_SCALE_ZERO,
            ActionType.KUBERNETES_NETWORK_POLICY_ISOLATE,
            ActionType.KUBERNETES_DNS_EGRESS_POLICY_REMOVE);
    private static final Set<String> BASE_KEYS = Set.of(
            "subscriptionId", "tenantId", "clusterResourceId", "namespace", "resourceKind");
    private static final Set<String> POD_KEYS = Set.of(
            "subscriptionId", "tenantId", "clusterResourceId", "namespace", "resourceKind",
            "controllerKind", "controllerName");

    private final Map<String, GraphNode> nodes;
    private final KubernetesClientFacade client;
    private final Map<String, Change> changes = new ConcurrentHashMap<>();
    private String podActionId;

    public KubernetesScenarioActionAdapter(
            DependencyGraph graph, KubernetesClientFacade client) {
        this.nodes = graph.nodes().stream()
                .collect(Collectors.toUnmodifiableMap(GraphNode::id, node -> node));
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override public String name() { return "kubernetes-java"; }
    @Override public boolean liveCapable() { return true; }
    @Override public boolean supports(ScenarioAction action) {
        return action != null && ACTIONS.contains(action.type());
    }

    @Override
    public AdapterResult preflight(ScenarioAction action, ExecutionContext context) {
        Mapping mapping = map(action);
        if (mapping.error() != null) return mapping.error();
        String resource = mapping.resource();
        try {
            Map<String, String> namespaceLabels = client.readTargetIdentityLabels(NAMESPACE);
            if (!REQUIRED_NAMESPACE_LABELS.entrySet().stream()
                    .allMatch(entry -> entry.getValue().equals(namespaceLabels.get(entry.getKey())))) {
                return AdapterResult.unsupported("preflight", resource,
                        "Recovery namespace identity labels do not match the allowlist");
            }
            switch (action.type()) {
                case KUBERNETES_POD_DELETE -> {
                    synchronized (this) {
                        if (podActionId != null && !podActionId.equals(action.id())) {
                            return AdapterResult.unsupported("preflight", resource,
                                    "A run may delete only one explicitly bound pod");
                        }
                        podActionId = action.id();
                    }
                    KubernetesClientFacade.PodState pod =
                            client.readPod(NAMESPACE, mapping.binding().name());
                    String expectedKind = mapping.binding().configuration().get("controllerKind");
                    String expectedName = mapping.binding().configuration().get("controllerName");
                    if (pod.uid() == null || pod.controllerUid() == null
                            || !expectedKind.equals(pod.controllerKind())
                            || !expectedName.equals(pod.controllerName())) {
                        return AdapterResult.unsupported("preflight", resource,
                                "Pod is not owned by the explicitly bound replacement controller");
                    }
                    changes.putIfAbsent(action.id(), new PodChange(mapping.binding(), pod));
                }
                case KUBERNETES_DEPLOYMENT_SCALE_ZERO -> {
                    KubernetesClientFacade.DeploymentState deployment =
                            client.readDeployment(NAMESPACE, mapping.binding().name());
                    if (deployment.replicas() < 0 || deployment.replicas() > MAX_REPLICAS) {
                        return AdapterResult.unsupported("preflight", resource,
                                "Deployment replica count is outside the bounded recovery range");
                    }
                    if (deployment.resourceVersion() == null) {
                        return AdapterResult.unsupported("preflight", resource,
                                "Deployment resource version is unavailable");
                    }
                    changes.putIfAbsent(action.id(),
                            new DeploymentChange(mapping.binding(), deployment.replicas(),
                                    deployment.resourceVersion()));
                }
                case KUBERNETES_NETWORK_POLICY_ISOLATE,
                        KUBERNETES_DNS_EGRESS_POLICY_REMOVE -> {
                    Optional<V1NetworkPolicy> policy =
                            client.readNetworkPolicy(NAMESPACE, mapping.binding().name());
                    if (policy.isEmpty()) {
                        return AdapterResult.unsupported("preflight", resource,
                                "Explicitly named NetworkPolicy does not exist");
                    }
                    if (policy.get().getMetadata() == null
                            || policy.get().getMetadata().getUid() == null) {
                        return AdapterResult.unsupported("preflight", resource,
                                "NetworkPolicy UID is unavailable");
                    }
                    changes.putIfAbsent(action.id(),
                            new PolicyChange(mapping.binding(), policy.get()));
                }
                default -> {
                    return AdapterResult.unsupported("preflight", resource,
                            "Action has no Kubernetes operation mapping");
                }
            }
            return AdapterResult.success("preflight", resource,
                    "Typed namespaced resource is present and recovery state was captured");
        } catch (Exception exception) {
            return AdapterResult.failure("preflight", resource,
                    "Kubernetes preflight failed: " + safeException(exception));
        }
    }

    @Override
    public AdapterResult execute(ScenarioAction action, ExecutionContext context) {
        Change change = changes.get(action.id());
        if (change == null) {
            return AdapterResult.unsupported("execute", null,
                    "No validated resource binding and captured recovery state exist");
        }
        String resource = change.binding().resource();
        try {
            if (change instanceof PodChange pod) {
                client.deletePod(NAMESPACE, pod.binding().name(), pod.pod().uid());
            } else if (change instanceof DeploymentChange deployment) {
                client.setDeploymentReplicas(NAMESPACE, deployment.binding().name(), 0,
                        deployment.resourceVersion());
            } else if (change instanceof PolicyChange policy) {
                client.deleteNetworkPolicy(NAMESPACE, policy.binding().name(),
                        policy.policy().getMetadata().getUid());
            }
            return AdapterResult.success("execute", resource,
                    "Bounded typed Kubernetes operation completed");
        } catch (Exception exception) {
            return AdapterResult.failure("execute", resource,
                    "Kubernetes operation failed: " + safeException(exception));
        }
    }

    @Override
    public AdapterResult verify(ScenarioAction action, ExecutionContext context) {
        Change change = changes.get(action.id());
        if (change == null) return AdapterResult.unsupported(
                "verify-impact", null, "No captured operation state exists");
        String resource = change.binding().resource();
        try {
            boolean verified;
            if (change instanceof PodChange pod) {
                verified = awaitReplacement(pod, context.timeout());
            } else if (change instanceof DeploymentChange deployment) {
                verified = client.readDeployment(NAMESPACE, deployment.binding().name())
                        .replicas() == 0;
            } else {
                verified = client.readNetworkPolicy(NAMESPACE, change.binding().name()).isEmpty();
            }
            return verified
                    ? AdapterResult.success("verify-impact", resource,
                    "Requested Kubernetes resource-state impact was verified")
                    : AdapterResult.failure("verify-impact", resource, "Requested impact was not observed");
        } catch (Exception exception) {
            return AdapterResult.failure("verify-impact", resource,
                    "Impact verification failed: " + safeException(exception));
        }
    }

    @Override
    public AdapterResult rollback(ScenarioAction action, ExecutionContext context) {
        Change change = changes.get(action.id());
        if (change == null) return AdapterResult.success(
                "rollback", null, "No mutation state exists; rollback is already complete");
        String resource = change.binding().resource();
        try {
            if (change instanceof PodChange pod) {
                if (!podRecovered(pod, context.timeout())) {
                    return AdapterResult.failure("rollback", resource,
                            "Original or controller replacement pod is not ready");
                }
            } else if (change instanceof DeploymentChange deployment) {
                int current = client.readDeployment(NAMESPACE, deployment.binding().name()).replicas();
                if (current == 0) {
                    String currentVersion = client.readDeployment(
                            NAMESPACE, deployment.binding().name()).resourceVersion();
                    client.setDeploymentReplicas(
                            NAMESPACE, deployment.binding().name(), deployment.replicas(),
                            currentVersion);
                } else if (current != deployment.replicas()) {
                    return AdapterResult.failure("rollback", resource,
                            "Deployment changed concurrently; refusing to overwrite replicas");
                }
            } else if (change instanceof PolicyChange policy) {
                Optional<V1NetworkPolicy> current =
                        client.readNetworkPolicy(NAMESPACE, policy.binding().name());
                if (current.isEmpty()) {
                    client.createNetworkPolicy(NAMESPACE, policy.policy());
                } else if (!samePolicy(current.get(), policy.policy())) {
                    return AdapterResult.failure("rollback", resource,
                            "NetworkPolicy changed concurrently; refusing to overwrite it");
                }
            }
            return AdapterResult.success("rollback", resource,
                    "Captured resource state was restored or was already restored");
        } catch (Exception exception) {
            return AdapterResult.failure("rollback", resource,
                    "Rollback failed: " + safeException(exception));
        }
    }

    @Override
    public AdapterResult verifyRecovery(ScenarioAction action, ExecutionContext context) {
        Change change = changes.get(action.id());
        if (change == null) return AdapterResult.success(
                "verify-recovery", null, "No mutation state exists");
        String resource = change.binding().resource();
        try {
            boolean recovered;
            if (change instanceof PodChange pod) {
                recovered = podRecovered(pod, context.timeout());
            } else if (change instanceof DeploymentChange deployment) {
                recovered = client.readDeployment(NAMESPACE, deployment.binding().name())
                        .replicas() == deployment.replicas();
            } else {
                Optional<V1NetworkPolicy> current =
                        client.readNetworkPolicy(NAMESPACE, change.binding().name());
                recovered = current.isPresent()
                        && samePolicy(current.get(), ((PolicyChange) change).policy());
            }
            return recovered
                    ? AdapterResult.success("verify-recovery", resource, "Recovery was verified")
                    : AdapterResult.failure("verify-recovery", resource, "Recovery was not verified");
        } catch (Exception exception) {
            return AdapterResult.failure("verify-recovery", resource,
                    "Recovery verification failed: " + safeException(exception));
        }
    }

    private boolean awaitReplacement(PodChange pod, Duration timeout) throws Exception {
        Instant deadline = Instant.now().plus(timeout);
        do {
            if (client.findReadyReplacement(NAMESPACE, pod.pod().uid(),
                    pod.pod().controllerUid()).isPresent()) return true;
            Thread.sleep(Math.min(250, Math.max(1, Duration.between(Instant.now(), deadline).toMillis())));
        } while (Instant.now().isBefore(deadline));
        return false;
    }

    private boolean podRecovered(PodChange pod, Duration timeout) throws Exception {
        try {
            KubernetesClientFacade.PodState original =
                    client.readPod(NAMESPACE, pod.binding().name());
            if (pod.pod().uid().equals(original.uid()) && original.ready()) return true;
        } catch (Exception ignored) {
            // A deleted original pod is expected; replacement verification follows.
        }
        return awaitReplacement(pod, timeout);
    }

    private static boolean samePolicy(V1NetworkPolicy first, V1NetworkPolicy second) {
        return Objects.equals(first.getSpec(), second.getSpec());
    }

    private Mapping map(ScenarioAction action) {
        if (!supports(action)) return Mapping.error(AdapterResult.unsupported(
                "map-action", null, "Action has no Kubernetes operation mapping"));
        if (!action.parameters().isEmpty()) return Mapping.error(AdapterResult.unsupported(
                "map-action", null, "Kubernetes actions do not accept operation parameters"));
        ScopeSelector scope = action.scope();
        if (scope == null || scope.nodeIds().size() != 1 || !scope.nodeTypes().isEmpty()
                || !scope.edgeIds().isEmpty() || !scope.boundaryLocations().isEmpty()
                || scope.capability() != null || !scope.metadataMatches().isEmpty()) {
            return Mapping.error(AdapterResult.unsupported("map-action", null,
                    "Kubernetes actions require exactly one explicit node ID and no selectors"));
        }
        GraphNode node = nodes.get(scope.nodeIds().iterator().next());
        if (node == null || node.adapterBinding() == null) {
            return Mapping.error(AdapterResult.unsupported(
                    "map-resource", null, "Target node is unbound"));
        }
        AdapterBinding raw = node.adapterBinding();
        if (!"kubernetes".equals(raw.adapterType())) {
            return Mapping.error(AdapterResult.unsupported(
                    "map-resource", null, "Target binding is not the Kubernetes adapter"));
        }
        Map<String, String> config = raw.configuration();
        String expectedKind = expectedKind(action.type());
        Set<String> expectedKeys = "Pod".equals(expectedKind) ? POD_KEYS : BASE_KEYS;
        if (!config.keySet().equals(expectedKeys)
                || !SUBSCRIPTION_ID.equals(config.get("subscriptionId"))
                || !TENANT_ID.equals(config.get("tenantId"))
                || !CLUSTER_RESOURCE_ID.equals(config.get("clusterResourceId"))
                || !NAMESPACE.equals(config.get("namespace"))
                || !expectedKind.equals(config.get("resourceKind"))
                || !validName(raw.resourceId())) {
            return Mapping.error(AdapterResult.unsupported("map-resource", null,
                    "Binding is not an exact allowed namespaced recovery resource"));
        }
        if ("Pod".equals(expectedKind)
                && (!validName(config.get("controllerName"))
                || !Set.of("Deployment", "ReplicaSet", "StatefulSet")
                .contains(config.get("controllerKind")))) {
            return Mapping.error(AdapterResult.unsupported("map-resource", null,
                    "Pod replacement controller binding is invalid"));
        }
        Binding binding = new Binding(expectedKind, raw.resourceId(), config);
        return new Mapping(binding, binding.resource(), null);
    }

    private static String expectedKind(ActionType type) {
        return switch (type) {
            case KUBERNETES_POD_DELETE -> "Pod";
            case KUBERNETES_DEPLOYMENT_SCALE_ZERO -> "Deployment";
            case KUBERNETES_NETWORK_POLICY_ISOLATE,
                    KUBERNETES_DNS_EGRESS_POLICY_REMOVE -> "NetworkPolicy";
            default -> "";
        };
    }

    private static boolean validName(String name) {
        return name != null && name.length() <= 253 && RESOURCE_NAME.matcher(name).matches()
                && !name.toLowerCase(Locale.ROOT).contains("prod");
    }

    private static String safeException(Exception exception) {
        String name = exception.getClass().getSimpleName();
        return name.isBlank() ? "operation error" : name;
    }

    private record Mapping(Binding binding, String resource, AdapterResult error) {
        static Mapping error(AdapterResult result) { return new Mapping(null, null, result); }
    }
    private record Binding(String kind, String name, Map<String, String> configuration) {
        String resource() { return NAMESPACE + "/" + kind + "/" + name; }
    }
    private sealed interface Change permits PodChange, DeploymentChange, PolicyChange {
        Binding binding();
    }
    private record PodChange(
            Binding binding, KubernetesClientFacade.PodState pod) implements Change {}
    private record DeploymentChange(
            Binding binding, int replicas, String resourceVersion) implements Change {}
    private record PolicyChange(
            Binding binding, V1NetworkPolicy policy) implements Change {}
}
