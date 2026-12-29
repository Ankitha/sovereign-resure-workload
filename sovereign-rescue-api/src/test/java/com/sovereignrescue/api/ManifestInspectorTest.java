package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ManifestInspectorTest {
    private final ManifestInspector inspector = new ManifestInspector(new ObjectMapper());
    static String deployment(String name) {
        return """
                apiVersion: apps/v1
                kind: Deployment
                metadata:
                  name: %s
                spec:
                  replicas: 1
                  template:
                    metadata:
                      labels: {app: arbitrary}
                    spec:
                      serviceAccountName: %s-account
                      imagePullSecrets: [{name: pull-token}]
                      containers:
                        - name: worker
                          image: public.example/%s:1
                          readinessProbe:
                            httpGet: {path: /health, port: 8080}
                          env:
                            - name: PASSWORD
                              value: NEVER_STORE_THIS_PASSWORD
                            - name: DATABASE_URL
                              value: "postgres://admin:SUPER_SECRET_PASSWORD@db.private:5432/orders?token=HIDDEN_TOKEN"
                            - name: API_TOKEN
                              valueFrom:
                                secretKeyRef: {name: arbitrary-token, key: credential}
                          envFrom:
                            - secretRef: {name: shared-token}
                      volumes:
                        - name: disk
                          persistentVolumeClaim: {claimName: %s-disk}
                """.formatted(name, name, name, name);
    }
    @Test void arbitraryNamesMultiDocumentAndSecretReferencesOnly() throws Exception {
        String yaml = deployment("billing-otter") + """
                ---
                apiVersion: v1
                kind: Secret
                metadata: {name: arbitrary-token}
                data: {credential: U0VDUkVUX1ZBTFVF}
                stringData: {token: DO_NOT_PERSIST}
                ---
                apiVersion: v1
                kind: Service
                metadata: {name: billing-edge}
                spec: {type: ExternalName, externalName: upstream.example}
                ---
                apiVersion: rbac.authorization.k8s.io/v1
                kind: RoleBinding
                metadata: {name: billing-access}
                roleRef: {name: read-only, kind: Role}
                """;
        var result = inspector.inspect(yaml, "lab");
        assertThat(result.selection().deployment()).isEqualTo("billing-otter");
        assertThat(result.discovery().dependencies()).anySatisfy(d -> {
            assertThat(d.name()).isEqualTo("billing-otter-disk");
            assertThat(d.type()).isEqualTo("pvc");
            assertThat(d.boundary()).isEqualTo("unknown");
        });
        String json = new ObjectMapper().writeValueAsString(result);
        assertThat(json).contains("db.private", "arbitrary-token", "shared-token", "pull-token", "billing-access", "external")
                .doesNotContain("SUPER_SECRET_PASSWORD", "NEVER_STORE", "HIDDEN_TOKEN", "DO_NOT_PERSIST", "U0VDUkVUX1ZBTFVF", "credential", "admin");
    }
    @Test void parsesNestedListsAndSelectsNamespace() {
        String yaml = """
                apiVersion: v1
                kind: List
                items:
                - apiVersion: v1
                  kind: List
                  items:
                  - apiVersion: v1
                    kind: Service
                    metadata: {name: zephyr}
                    spec: {ports: [{port: 8090}]}
                - apiVersion: v1
                  kind: Service
                  metadata: {name: unrelated, namespace: other}
                """;
        var discovery = inspector.inspect(yaml, "lab").discovery();
        assertThat(discovery.dependencies()).extracting(Models.Dependency::name).containsExactly("zephyr");
        assertThat(discovery.warnings()).anyMatch(w -> w.contains("another namespace"));
    }
    @Test void rejectsUnsafeYamlDuplicateKeysAndExternalFileInputs() {
        for (String input : new String[]{
                "!!java.net.URL ['https://example.org']",
                "kind: Service\nkind: Secret\nmetadata: {name: x}",
                "https://example.org/deployment.yaml",
                "C:\\sensitive\\manifest.yaml",
                "kind: List\nitems: [{kind: Service}]"
        }) assertThatThrownBy(() -> inspector.inspect(input, "lab")).isInstanceOf(ApiException.class);
    }
    @Test void multipleDeploymentsCannotSilentlySelectFirst() {
        var result = inspector.inspect(deployment("warehouse") + "---\n" + deployment("billing"), "lab");
        assertThat(result.selection()).isNull();
        assertThat(result.discovery().dependencies()).extracting(Models.Dependency::name)
                .contains("public.example/warehouse:1", "public.example/billing:1");
    }
}
