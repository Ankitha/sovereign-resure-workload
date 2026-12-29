package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.util.*;
import static com.sovereignrescue.api.Models.*;
import static org.assertj.core.api.Assertions.*;

class LiveRunnerTest {
    static final String ORIGINAL = "public.example/demo:1";
    static final String LOCAL = "registry.lab/demo:1";
    private final ObjectMapper mapper = new ObjectMapper();
    private RescueProperties config;
    private MetadataStore store;
    private FakeKubectl kubectl;
    private LiveRunner runner;
    private Path directory;
    @BeforeEach void setup() throws Exception {
        directory = Path.of("target", "test-data", UUID.randomUUID().toString());
        config = new RescueProperties();
        config.setMetadataPath(directory.resolve("metadata.json").toString());
        config.setLiveEnabled(true);
        config.setObservationTimeoutSeconds(1);
        config.setPollMillis(10);
        config.setClusters(List.of(new RescueProperties.Cluster("lab-cluster", "Lab", "allowlisted-context", List.of("lab"))));
        config.setTargets(List.of(new RescueProperties.Target("lab-cluster", "lab", "demo", "worker", true, Map.of(ORIGINAL, LOCAL))));
        store = new MetadataStore(mapper, config);
        store.save(MetadataStoreTest.stored("workload"));
        kubectl = new FakeKubectl(config, mapper);
        runner = new LiveRunner(config, kubectl, mapper, store);
    }
    @AfterEach void cleanup() throws Exception { store.close(); MetadataStoreTest.delete(directory); }
    private Run run() {
        Run run = new Run();
        run.id = UUID.randomUUID().toString(); run.workloadId = "workload"; run.mode = "live";
        run.status = "RUNNING"; run.startedAt = java.time.Instant.now().toString();
        store.save(run);
        return run;
    }
    @Test void observesActualImageFailureThenAlwaysRestoresOriginal() {
        Run run = run();
        runner.execute(store.workload("workload"), run, true, false, null);
        assertThat(run.status).isEqualTo("FAILURE_OBSERVED");
        assertThat(run.evidence).anySatisfy(e -> {
            assertThat(e.requirement()).isEqualTo("image-failure-observed");
            assertThat(e.source()).isEqualTo("live");
            assertThat(e.raw()).contains("ErrImagePull", "eventReason");
        });
        assertThat(kubectl.image).isEqualTo(ORIGINAL);
        assertThat(kubectl.patches).hasSize(2);
        assertThat(run.status).doesNotContain("READY");
        assertThat(store.run("workload", run.id).finishedAt).isNotNull();
    }
    @Test void approvedLocalMappingRecoversFreshRolloutWithMeasuredEvidenceThenRestores() {
        Run run = run();
        runner.execute(store.workload("workload"), run, true, true, LOCAL);
        assertThat(run.status).isEqualTo("RECOVERY_OBSERVED");
        assertThat(kubectl.patches).hasSize(3).contains(LOCAL).endsWith(ORIGINAL);
        assertThat(run.evidence).anySatisfy(e -> {
            assertThat(e.requirement()).isEqualTo("recovery-demonstrated");
            assertThat(e.result()).isEqualTo("PASS");
            assertThat(e.raw()).contains("elapsedMillis", LOCAL, "observedGeneration");
        });
        assertThat(run.scores.retest().readiness()).isBetween(1, 99);
        assertThat(run.evidence).anyMatch(e -> e.requirement().equals("application-data-integrity") && e.result().equals("UNKNOWN"));
    }
    @Test void unapprovedDisabledAndUnmappedRequestsNeverMutate() {
        assertThatThrownBy(() -> runner.guard(store.workload("workload"), false))
                .isInstanceOf(ApiException.class).hasMessageContaining("approval");
        config.setLiveEnabled(false);
        assertThatThrownBy(() -> runner.guard(store.workload("workload"), true))
                .isInstanceOf(ApiException.class).hasMessageContaining("disabled");
        config.setLiveEnabled(true);
        Run run = run();
        runner.execute(store.workload("workload"), run, true, true, "not-allowlisted/image:1");
        assertThat(run.status).isEqualTo("BLOCKED");
        assertThat(kubectl.patches).isEmpty();
    }
    @Test void permissionsArePreflightedBeforeMutation() {
        kubectl.permissions = false;
        Run run = run();
        runner.execute(store.workload("workload"), run, true, false, null);
        assertThat(run.status).isEqualTo("BLOCKED");
        assertThat(kubectl.patches).isEmpty();
    }
    @Test void failedRecoveryTimesOutAndRollsBackWithoutReadyClaim() {
        kubectl.failLocalHealth = true;
        Run run = run();
        runner.execute(store.workload("workload"), run, true, true, LOCAL);
        assertThat(run.status).isEqualTo("FAILED");
        assertThat(kubectl.image).isEqualTo(ORIGINAL);
        assertThat(kubectl.patches).hasSize(3);
        assertThat(run.evidence).noneMatch(e -> e.requirement().equals("recovery-demonstrated") && e.result().equals("PASS"));
    }
    @Test void healthyUnrelatedPodsCannotPassSelectedDeploymentBaseline() {
        kubectl.unrelatedPods = true;
        Run run = run();
        runner.execute(store.workload("workload"), run, true, false, null);
        assertThat(run.status).isEqualTo("BLOCKED");
        assertThat(kubectl.patches).isEmpty();
    }
    @Test void missingFailureEventsDoesNotInferFailureFromCachedPods() {
        kubectl.includeFailureEvent = false;
        Run run = run();
        runner.execute(store.workload("workload"), run, true, false, null);
        assertThat(run.status).isEqualTo("FAILED");
        assertThat(kubectl.image).isEqualTo(ORIGINAL);
        assertThat(run.evidence).noneMatch(e -> e.requirement().equals("image-failure-observed") && e.result().equals("PASS"));
    }
    @Test void concurrentImageChangeIsNotOverwrittenAndQuarantinesTarget() {
        kubectl.concurrentChange = true;
        Run run = run();
        runner.execute(store.workload("workload"), run, true, false, null);
        assertThat(run.status).isEqualTo("ROLLBACK_FAILED");
        assertThat(kubectl.image).isEqualTo("operator.example/changed:2");
        int count = kubectl.patches.size();
        Run next = run();
        runner.execute(store.workload("workload"), next, true, false, null);
        assertThat(next.status).isEqualTo("BLOCKED");
        assertThat(kubectl.patches).hasSize(count);
    }

    /** In-memory protocol double. Never launches kubectl or contacts a Kubernetes API. */
    static class FakeKubectl extends KubectlClient {
        final ObjectMapper mapper;
        String image = ORIGINAL;
        int generation = 1;
        boolean permissions = true;
        boolean failLocalHealth;
        boolean unrelatedPods;
        boolean includeFailureEvent = true;
        boolean concurrentChange;
        final List<String> patches = new ArrayList<>();
        FakeKubectl(RescueProperties config, ObjectMapper mapper) { super(config, mapper); this.mapper = mapper; }
        @Override public String command(String cluster, String namespace, String... args) {
            assertThat(cluster).isEqualTo("lab-cluster");
            assertThat(namespace).isEqualTo("lab");
            if (args[0].equals("auth")) return permissions ? "yes" : "no";
            assertThat(args[0]).isEqualTo("patch");
            assertThat(args[2]).isEqualTo("demo");
            try {
                JsonNode patch = mapper.readTree(args[5]);
                assertThat(patch.get(0).path("value").asText()).isEqualTo("deployment-uid");
                assertThat(patch.get(2).path("value").asText()).isEqualTo("worker");
                assertThat(patch.get(3).path("value").asText()).isEqualTo(image);
                image = patch.get(4).path("value").asText();
                generation++;
                patches.add(image);
                return "{}";
            } catch (Exception e) { throw new AssertionError(e); }
        }
        @Override public JsonNode json(String cluster, String namespace, String... args) {
            assertThat(namespace).isEqualTo("lab");
            boolean failure = image.contains(".invalid/");
            boolean healthy = !failure && !(failLocalHealth && image.equals(LOCAL));
            ObjectNode result = mapper.createObjectNode();
            switch (args[1]) {
                case "deployment" -> {
                    ObjectNode metadata = result.putObject("metadata").put("uid", "deployment-uid")
                            .put("generation", generation).put("resourceVersion", Integer.toString(generation));
                    metadata.putObject("annotations").put("sovereign-rescue.io/allow-disruption", "true");
                    ObjectNode spec = result.putObject("spec").put("replicas", 1);
                    ObjectNode container = spec.putObject("template").putObject("spec")
                            .putArray("containers").addObject().put("name", "worker").put("image", image);
                    container.putObject("readinessProbe").putObject("httpGet").put("path", "/health").put("port", 8080);
                    result.putObject("status").put("observedGeneration", generation).put("replicas", 1)
                            .put("updatedReplicas", 1).put("readyReplicas", healthy ? 1 : 0).put("availableReplicas", healthy ? 1 : 0);
                }
                case "replicasets" -> {
                    ObjectNode set = result.putArray("items").addObject();
                    set.putObject("metadata").put("uid", "set-uid").putArray("ownerReferences").addObject()
                            .put("uid", "deployment-uid").put("controller", true);
                }
                case "pods" -> {
                    ObjectNode pod = result.putArray("items").addObject();
                    pod.putObject("metadata").put("uid", "pod-" + generation).putArray("ownerReferences").addObject()
                            .put("uid", unrelatedPods ? "unrelated-set" : "set-uid").put("controller", true);
                    pod.putObject("spec").putArray("containers").addObject().put("name", "worker").put("image", image);
                    ObjectNode status = pod.putObject("status");
                    status.putArray("conditions").addObject().put("type", "Ready").put("status", healthy ? "True" : "False");
                    ObjectNode container = status.putArray("containerStatuses").addObject().put("name", "worker")
                            .put("ready", healthy).put("imageID", healthy ? "containerd://sha256:observed" : "");
                    if (failure) container.putObject("state").putObject("waiting").put("reason", "ErrImagePull");
                }
                case "events" -> {
                    ArrayNode events = result.putArray("items");
                    if (failure && includeFailureEvent) events.addObject().put("reason", "Failed").putObject("involvedObject").put("uid", "pod-" + generation);
                    if (concurrentChange) image = "operator.example/changed:2";
                }
                default -> throw new AssertionError("Unexpected kubectl read: " + Arrays.toString(args));
            }
            return result;
        }
    }
}
