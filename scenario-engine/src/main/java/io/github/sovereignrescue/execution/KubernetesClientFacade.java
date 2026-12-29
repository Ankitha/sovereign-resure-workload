package io.github.sovereignrescue.execution;

import io.kubernetes.client.openapi.models.V1NetworkPolicy;

import java.util.Optional;
import java.util.Map;

public interface KubernetesClientFacade {
    Map<String, String> readTargetIdentityLabels(String namespace) throws Exception;

    PodState readPod(String namespace, String name) throws Exception;
    void deletePod(String namespace, String name, String uid) throws Exception;
    Optional<PodState> findReadyReplacement(
            String namespace, String deletedUid, String controllerUid) throws Exception;

    DeploymentState readDeployment(String namespace, String name) throws Exception;
    void setDeploymentReplicas(
            String namespace, String name, int replicas, String expectedResourceVersion)
            throws Exception;

    Optional<V1NetworkPolicy> readNetworkPolicy(String namespace, String name) throws Exception;
    void deleteNetworkPolicy(String namespace, String name, String uid) throws Exception;
    void createNetworkPolicy(String namespace, V1NetworkPolicy policy) throws Exception;

    record PodState(
            String name, String uid, String controllerKind, String controllerName,
            String controllerUid, boolean ready) {}
    record DeploymentState(String name, int replicas, String resourceVersion) {}
}
