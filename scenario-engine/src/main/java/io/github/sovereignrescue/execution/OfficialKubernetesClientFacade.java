package io.github.sovereignrescue.execution;

import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.apis.AppsV1Api;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.apis.NetworkingV1Api;
import io.kubernetes.client.openapi.models.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class OfficialKubernetesClientFacade implements KubernetesClientFacade {
    private final CoreV1Api core;
    private final AppsV1Api apps;
    private final NetworkingV1Api networking;

    public OfficialKubernetesClientFacade(ApiClient client) {
        core = new CoreV1Api(client);
        apps = new AppsV1Api(client);
        networking = new NetworkingV1Api(client);
    }

    @Override
    public Map<String, String> readTargetIdentityLabels(String namespace) throws ApiException {
        V1ConfigMap value = core.readNamespacedConfigMap(
                "sovereign-rescue-target-identity", namespace).execute();
        return value.getMetadata() == null || value.getMetadata().getLabels() == null
                ? Map.of() : Map.copyOf(value.getMetadata().getLabels());
    }

    @Override
    public PodState readPod(String namespace, String name) throws ApiException {
        return podState(core.readNamespacedPod(name, namespace).execute());
    }

    @Override
    public void deletePod(String namespace, String name, String uid) throws ApiException {
        core.deleteNamespacedPod(name, namespace)
                .body(new V1DeleteOptions().preconditions(new V1Preconditions().uid(uid)))
                .execute();
    }

    @Override
    public Optional<PodState> findReadyReplacement(
            String namespace, String deletedUid, String controllerUid) throws ApiException {
        return core.listNamespacedPod(namespace).execute().getItems().stream()
                .map(OfficialKubernetesClientFacade::podState)
                .filter(pod -> !deletedUid.equals(pod.uid()))
                .filter(pod -> controllerUid.equals(pod.controllerUid()))
                .filter(PodState::ready)
                .findFirst();
    }

    @Override
    public DeploymentState readDeployment(String namespace, String name) throws ApiException {
        V1Deployment deployment = apps.readNamespacedDeployment(name, namespace).execute();
        Integer replicas = deployment.getSpec() == null ? null : deployment.getSpec().getReplicas();
        String resourceVersion = deployment.getMetadata() == null
                ? null : deployment.getMetadata().getResourceVersion();
        return new DeploymentState(name, replicas == null ? 1 : replicas, resourceVersion);
    }

    @Override
    public void setDeploymentReplicas(
            String namespace, String name, int replicas, String expectedResourceVersion)
            throws ApiException {
        V1Deployment deployment = apps.readNamespacedDeployment(name, namespace).execute();
        if (deployment.getSpec() == null) {
            throw new IllegalStateException("Deployment has no spec");
        }
        String currentVersion = deployment.getMetadata() == null
                ? null : deployment.getMetadata().getResourceVersion();
        if (!java.util.Objects.equals(expectedResourceVersion, currentVersion)) {
            throw new IllegalStateException("Deployment changed after preflight");
        }
        deployment.getSpec().setReplicas(replicas);
        apps.replaceNamespacedDeployment(name, namespace, deployment).execute();
    }

    @Override
    public Optional<V1NetworkPolicy> readNetworkPolicy(String namespace, String name)
            throws ApiException {
        try {
            return Optional.of(networking.readNamespacedNetworkPolicy(name, namespace).execute());
        } catch (ApiException exception) {
            if (exception.getCode() == 404) return Optional.empty();
            throw exception;
        }
    }

    @Override
    public void deleteNetworkPolicy(String namespace, String name, String uid) throws ApiException {
        try {
            networking.deleteNamespacedNetworkPolicy(name, namespace)
                    .body(new V1DeleteOptions().preconditions(new V1Preconditions().uid(uid)))
                    .execute();
        } catch (ApiException exception) {
            if (exception.getCode() != 404) throw exception;
        }
    }

    @Override
    public void createNetworkPolicy(String namespace, V1NetworkPolicy policy) throws ApiException {
        V1ObjectMeta metadata = policy.getMetadata();
        if (metadata == null) throw new IllegalArgumentException("NetworkPolicy metadata is required");
        metadata.setResourceVersion(null);
        metadata.setUid(null);
        metadata.setCreationTimestamp(null);
        metadata.setManagedFields(null);
        metadata.setGeneration(null);
        networking.createNamespacedNetworkPolicy(namespace, policy).execute();
    }

    private static PodState podState(V1Pod pod) {
        V1ObjectMeta metadata = pod.getMetadata();
        V1OwnerReference owner = metadata == null || metadata.getOwnerReferences() == null
                ? null : metadata.getOwnerReferences().stream()
                .filter(reference -> Boolean.TRUE.equals(reference.getController()))
                .findFirst().orElse(null);
        boolean ready = pod.getStatus() != null && pod.getStatus().getConditions() != null
                && pod.getStatus().getConditions().stream().anyMatch(condition ->
                "Ready".equals(condition.getType()) && "True".equals(condition.getStatus()));
        return new PodState(
                metadata == null ? null : metadata.getName(),
                metadata == null ? null : metadata.getUid(),
                owner == null ? null : owner.getKind(),
                owner == null ? null : owner.getName(),
                owner == null ? null : owner.getUid(),
                ready);
    }
}
