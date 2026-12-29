package com.sovereignrescue.api;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import static com.sovereignrescue.api.Models.*;
import static com.sovereignrescue.api.EvidenceSupport.*;

@Service
public class LiveRunner {
    private final RescueProperties properties;
    private final KubectlClient kubectl;
    private final ObjectMapper mapper;
    private final MetadataStore store;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    public LiveRunner(RescueProperties properties, KubectlClient kubectl, ObjectMapper mapper, MetadataStore store) {
        this.properties = properties; this.kubectl = kubectl; this.mapper = mapper; this.store = store;
    }

    public RescueProperties.Target guard(StoredWorkload stored, boolean approved) {
        if (!approved) throw new ApiException(403, "Explicit approval required for live disruption or recovery");
        if (!properties.isLiveEnabled()) throw ApiException.blocked("Live execution disabled; configure rescue.live-enabled and an explicit non-production target");
        Workload workload = stored.workload();
        kubectl.cluster(workload.clusterId(), workload.namespace());
        if (stored.selection() == null) throw ApiException.blocked("Live requires exactly one selected Deployment");
        if (production(workload.namespace()) || production(workload.environment()))
            throw ApiException.blocked("Production namespaces/environments cannot be disrupted");
        if (Set.of("default", "kube-system", "kube-public", "kube-node-lease").contains(workload.namespace()))
            throw ApiException.blocked("Live execution requires a dedicated non-system lab namespace");
        Selection selection = stored.selection();
        KubectlClient.resourceName(selection.deployment());
        RescueProperties.Target target = properties.getTargets().stream()
                .filter(t -> Objects.equals(t.clusterId(), workload.clusterId())
                        && Objects.equals(t.namespace(), workload.namespace())
                        && Objects.equals(t.deployment(), selection.deployment()) && t.nonProduction())
                .findFirst().orElseThrow(() -> ApiException.blocked("No explicit non-production target allowlist entry"));
        if (!selection.containers().contains(target.container()))
            throw ApiException.blocked("Allowlisted container not found in selected Deployment");
        return target;
    }
    private boolean production(String value) {
        return value != null && value.toLowerCase(Locale.ROOT).matches(".*(^|[-_\\s])(prod|production)([-_\\s]|$).*");
    }

    public void execute(StoredWorkload stored, Run run, boolean approved, boolean retest, String localImage) {
        RescueProperties.Target target = guard(stored, approved);
        Workload workload = stored.workload();
        String key = workload.clusterId() + "/" + workload.namespace() + "/" + target.deployment();
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        if (!lock.tryLock()) throw ApiException.blocked("Another run is operating on this Deployment");
        String original = null;
        String changedImage = null;
        String uid = null;
        int index = -1;
        boolean mutationAttempted = false;
        String failureImage = "sovereign-rescue.invalid/disruption:" + UUID.randomUUID();
        Instant recoveryStart = null;
        try {
            // A crash cannot guarantee finally: quarantine persisted interrupted/rollback-failed scopes.
            for (Workload previous : store.workloads()) {
                if (!Objects.equals(previous.clusterId(), workload.clusterId()) || !previous.namespace().equals(workload.namespace())) continue;
                StoredWorkload previousStored = store.workload(previous.id());
                if (previousStored.selection() == null || !target.deployment().equals(previousStored.selection().deployment())) continue;
                if (store.runs(previous.id()).stream().anyMatch(r -> !r.id.equals(run.id)
                        && Set.of("INTERRUPTED", "ROLLBACK_FAILED").contains(r.status)))
                    throw ApiException.blocked("Target quarantined after an interrupted/rollback-failed run; operator reconciliation required");
            }
            phase(run, "PREFLIGHT");
            for (String[] permission : List.of(new String[]{"get", "deployments/" + target.deployment()},
                    new String[]{"patch", "deployments/" + target.deployment()},
                    new String[]{"list", "pods"}, new String[]{"list", "replicasets"}, new String[]{"list", "events"})) {
                if (!kubectl.command(workload.clusterId(), workload.namespace(), "auth", "can-i", permission[0], permission[1]).equals("yes"))
                    throw ApiException.blocked("Missing preflight permission: " + permission[0] + " " + permission[1]);
            }
            JsonNode deployment = deployment(workload, target);
            if (!deployment.path("metadata").path("annotations").path("sovereign-rescue.io/allow-disruption").asText().equals("true"))
                throw ApiException.blocked("Selected Deployment requires annotation sovereign-rescue.io/allow-disruption=true");
            if (deployment.path("spec").path("paused").asBoolean()) throw ApiException.blocked("Paused Deployment cannot be tested");
            int replicas = deployment.path("spec").path("replicas").asInt(1);
            if (replicas < 1 || replicas > 3) throw ApiException.blocked("Live supports only non-production Deployments with 1..3 replicas");
            ArrayNode containers = (ArrayNode) deployment.path("spec").path("template").path("spec").path("containers");
            for (int i = 0; i < containers.size(); i++)
                if (containers.get(i).path("name").asText().equals(target.container())) index = i;
            if (index < 0) throw ApiException.blocked("Selected container no longer exists");
            JsonNode container = containers.get(index);
            if (!container.has("readinessProbe")) throw ApiException.blocked("Selected container must declare a readiness probe");
            original = container.path("image").asText();
            if (!original.matches("[A-Za-z0-9._:/@-]{1,500}")) throw ApiException.blocked("Unsupported original image reference");
            if (retest && (localImage == null || target.localImages() == null
                    || !localImage.equals(target.localImages().get(original))
                    || localImage.equals(original) || !localImage.matches("[A-Za-z0-9._:/@-]{1,500}")))
                throw ApiException.blocked("localImage must match the configured mapping for the selected container's current image and differ from it");
            uid = deployment.path("metadata").path("uid").asText();
            if (uid.isBlank()) throw ApiException.blocked("Deployment UID missing");
            Observation baseline = observe(workload, target, uid, original, false);
            if (!baseline.healthy()) throw ApiException.blocked("Selected Deployment is not fully rolled out and probe-ready before disruption");
            run.evidence.add(evidence(run, "baseline-rollout", "Current Deployment and owned pods match desired image and readiness", "PASS", "live", 90, baseline.raw()));
            // Observed cached readiness is not itself recovery proof.
            run.evidence.add(evidence(run, "recovery-demonstrated", "Recovery has not yet been exercised", "UNKNOWN", "live", 0, "{}"));
            if (!retest) run.scores = new Scores(score(run.evidence), run.scores.after(), run.scores.retest());
            event(run, "warning", "Approved image-reference disruption starting",
                    "deployment=" + target.deployment() + "; uid=" + uid + "; container=" + target.container()
                            + "; originalImage=" + original + "; injectedImage=" + failureImage);
            phase(run, retest ? "RETEST_DISRUPTION" : "DISRUPTION");
            changedImage = failureImage;
            mutationAttempted = true;
            patch(workload, target, uid, index, original, failureImage);
            Observation failure = await(workload, target, uid, failureImage, true);
            run.evidence.add(evidence(run, "image-failure-observed", "Owned pod reported actual image-reference failure", "PASS", "live", 95, failure.raw()));
            run.evidence.add(evidence(run, "recovery-demonstrated", "Failure observed; recovery still required", "FAIL", "live", 95, failure.raw()));
            phase(run, retest ? "LOCAL_IMAGE_RECOVERY" : "FAILURE_OBSERVED");
            if (retest) {
                recoveryStart = Instant.now();
                // Persist intent before mutation, for operator crash reconciliation.
                event(run, "warning", "Approved local image recovery starting", "approvedImage=" + localImage);
                store.save(run);
                changedImage = localImage;
                patch(workload, target, uid, index, failureImage, localImage);
                Observation recovered = await(workload, target, uid, localImage, false);
                long elapsedMillis = Duration.between(recoveryStart, Instant.now()).toMillis();
                run.evidence.add(evidence(run, "recovery-demonstrated", "Fresh local-image rollout and owned pods passed readiness probes", "PASS", "live", 95,
                        "{\"elapsedMillis\":" + elapsedMillis + ",\"observation\":" + recovered.raw() + "}"));
                String rtoResult = workload.rtoSeconds() == null ? "UNKNOWN"
                        : elapsedMillis <= workload.rtoSeconds() * 1000L ? "PASS" : "FAIL";
                run.evidence.add(evidence(run, "recovery-time-objective", "Measured local-image recovery duration against requested RTO", rtoResult,
                        "live", workload.rtoSeconds() == null ? 0 : 95,
                        "{\"elapsedMillis\":" + elapsedMillis + ",\"rtoSeconds\":" + workload.rtoSeconds() + "}"));
                event(run, "info", "Local image recovery observed", "Recovery elapsed milliseconds: " + elapsedMillis);
            }
            run.status = retest ? "RECOVERY_OBSERVED" : "FAILURE_OBSERVED";
        } catch (RuntimeException e) {
            run.status = mutationAttempted ? "FAILED" : "BLOCKED";
            event(run, "error", "Live execution did not complete", e instanceof ApiException ? e.getMessage() : "Unexpected Deployment structure");
            run.evidence.add(evidence(run, retest ? "recovery-demonstrated" : "image-failure-observed",
                    "Execution blocked or timed out; no success inferred", mutationAttempted ? "FAIL" : "UNKNOWN", "live",
                    mutationAttempted ? 90 : 0, "{}"));
        } finally {
            try {
                if (mutationAttempted) {
                    run.phase = "ROLLBACK";
                    // Persistence failure must never prevent the best-effort compensating mutation.
                    try { store.save(run); }
                    catch (RuntimeException ignored) {
                        event(run, "error", "Metadata unavailable during rollback", "Compensating rollback still attempted");
                    }
                    JsonNode current = deployment(workload, target);
                    String currentImage = current.path("spec").path("template").path("spec").path("containers").path(index).path("image").asText();
                    if (!current.path("metadata").path("uid").asText().equals(uid))
                        throw ApiException.blocked("Deployment was replaced; rollback refused");
                    if (!currentImage.equals(original)) {
                        // Do not overwrite concurrent operator/GitOps changes.
                        if (!currentImage.equals(failureImage) && !currentImage.equals(changedImage))
                            throw ApiException.blocked("Concurrent image change; manual reconciliation required");
                        patch(workload, target, uid, index, currentImage, original);
                    }
                    Observation rollback = await(workload, target, uid, original, false);
                    run.evidence.add(evidence(run, "rollback", "Original image restored and rollout observed", "PASS", "live", 95, rollback.raw()));
                    event(run, "info", "Rollback verified", "Original image restored; approved local recovery is not left deployed");
                }
            } catch (RuntimeException e) {
                run.status = "ROLLBACK_FAILED";
                event(run, "error", "Rollback needs immediate operator intervention",
                        "Reconcile selected deployment " + target.deployment() + ", container " + target.container()
                                + ", original image " + original + "; target is quarantined.");
                run.evidence.add(evidence(run, "rollback", "Original image rollout could not be verified", "FAIL", "live", 95, "{}"));
            } finally {
                run.evidence.add(evidence(run, "application-data-integrity", "Pod probes do not establish business transactions or RPO", "UNKNOWN", "live", 0, "{}"));
                Score result = score(run.evidence);
                run.scores = new Scores(run.scores.before(), retest ? run.scores.after() : result, retest ? result : run.scores.retest());
                run.phase = run.status.equals("ROLLBACK_FAILED") ? "MANUAL_RECONCILIATION_REQUIRED" : "COMPLETE";
                run.finishedAt = Instant.now().toString();
                try { store.save(run); } finally { lock.unlock(); }
            }
        }
    }

    private void phase(Run run, String phase) {
        run.phase = phase;
        store.save(run);
    }
    private JsonNode deployment(Workload workload, RescueProperties.Target target) {
        return kubectl.json(workload.clusterId(), workload.namespace(), "get", "deployment", target.deployment(), "-o", "json");
    }
    private void patch(Workload workload, RescueProperties.Target target, String uid, int index, String oldImage, String newImage) {
        JsonNode current = deployment(workload, target);
        String path = "/spec/template/spec/containers/" + index;
        ArrayNode patch = mapper.createArrayNode();
        patch.addObject().put("op", "test").put("path", "/metadata/uid").put("value", uid);
        patch.addObject().put("op", "test").put("path", "/metadata/resourceVersion").put("value", current.path("metadata").path("resourceVersion").asText());
        patch.addObject().put("op", "test").put("path", path + "/name").put("value", target.container());
        patch.addObject().put("op", "test").put("path", path + "/image").put("value", oldImage);
        patch.addObject().put("op", "replace").put("path", path + "/image").put("value", newImage);
        kubectl.command(workload.clusterId(), workload.namespace(), "patch", "deployment", target.deployment(), "--type=json", "-p", patch.toString());
    }
    private Observation await(Workload workload, RescueProperties.Target target, String uid, String image, boolean failure) {
        long deadline = System.nanoTime() + Duration.ofSeconds(properties.getObservationTimeoutSeconds()).toNanos();
        while (System.nanoTime() < deadline) {
            Observation observation = observe(workload, target, uid, image, failure);
            if (failure ? observation.failed() : observation.healthy()) return observation;
            try { Thread.sleep(properties.getPollMillis()); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ApiException(503, "Observation interrupted"); }
        }
        throw new ApiException(504, failure ? "No owned pod image failure and related event observed within timeout"
                : "No complete image rollout and owned-pod probe health observed within timeout");
    }
    private record Observation(boolean healthy, boolean failed, String raw) {}
    private Observation observe(Workload workload, RescueProperties.Target target, String uid, String image, boolean failure) {
        JsonNode deployment = deployment(workload, target);
        if (!deployment.path("metadata").path("uid").asText().equals(uid))
            throw ApiException.blocked("Deployment UID changed during observation");
        JsonNode sets = kubectl.json(workload.clusterId(), workload.namespace(), "get", "replicasets", "-o", "json");
        Set<String> ownedSets = new HashSet<>();
        for (JsonNode set : sets.path("items"))
            if (ownedBy(set, uid)) ownedSets.add(set.path("metadata").path("uid").asText());
        JsonNode pods = kubectl.json(workload.clusterId(), workload.namespace(), "get", "pods", "-o", "json");
        JsonNode events = failure ? kubectl.json(workload.clusterId(), workload.namespace(), "get", "events", "-o", "json") : mapper.createObjectNode();
        ArrayNode rawPods = mapper.createArrayNode();
        int ready = 0;
        boolean failed = false;
        for (JsonNode pod : pods.path("items")) {
            if (ownedSets.stream().noneMatch(owner -> ownedBy(pod, owner)) || pod.path("metadata").has("deletionTimestamp")) continue;
            boolean selectedImage = false;
            for (JsonNode container : pod.path("spec").path("containers"))
                if (container.path("name").asText().equals(target.container()) && container.path("image").asText().equals(image)) selectedImage = true;
            if (!selectedImage) continue;
            String podUid = pod.path("metadata").path("uid").asText();
            ObjectNode raw = rawPods.addObject().put("uid", podUid).put("image", image);
            boolean containerReady = false;
            String waiting = "";
            String imageId = "";
            for (JsonNode status : pod.path("status").path("containerStatuses")) {
                if (status.path("name").asText().equals(target.container())) {
                    containerReady = status.path("ready").asBoolean() && !status.path("imageID").asText().isBlank();
                    imageId = status.path("imageID").asText();
                    waiting = status.path("state").path("waiting").path("reason").asText();
                }
            }
            boolean podReady = false;
            for (JsonNode condition : pod.path("status").path("conditions"))
                if (condition.path("type").asText().equals("Ready") && condition.path("status").asText().equals("True")) podReady = true;
            raw.put("ready", containerReady && podReady).put("waitingReason", safeReason(waiting));
            raw.put("imageId", imageId.matches("[A-Za-z0-9._:/@-]{0,600}") ? imageId : "[omitted]");
            if (containerReady && podReady) ready++;
            if (Set.of("ImagePullBackOff", "ErrImagePull", "InvalidImageName", "ErrImageNeverPull").contains(waiting)) {
                for (JsonNode event : events.path("items")) {
                    if (event.path("involvedObject").path("uid").asText().equals(podUid)
                            && Set.of("Failed", "BackOff", "ErrImageNeverPull", "InspectFailed").contains(event.path("reason").asText())) {
                        raw.put("eventReason", event.path("reason").asText());
                        failed = true;
                    }
                }
            }
        }
        JsonNode status = deployment.path("status");
        int desired = deployment.path("spec").path("replicas").asInt(1);
        boolean templateMatches = false;
        for (JsonNode container : deployment.path("spec").path("template").path("spec").path("containers"))
            if (container.path("name").asText().equals(target.container()) && container.path("image").asText().equals(image)) templateMatches = true;
        boolean healthy = templateMatches && desired > 0 && ready == desired
                && status.path("observedGeneration").asLong() >= deployment.path("metadata").path("generation").asLong()
                && status.path("updatedReplicas").asInt() == desired && status.path("readyReplicas").asInt() == desired
                && status.path("availableReplicas").asInt() == desired && status.path("replicas").asInt() == desired;
        ObjectNode raw = mapper.createObjectNode().put("deploymentUid", uid)
                .put("generation", deployment.path("metadata").path("generation").asLong())
                .put("observedGeneration", status.path("observedGeneration").asLong()).put("desiredReplicas", desired);
        raw.set("pods", rawPods);
        return new Observation(healthy, templateMatches && failed, raw.toString());
    }
    private boolean ownedBy(JsonNode object, String uid) {
        for (JsonNode owner : object.path("metadata").path("ownerReferences"))
            if (owner.path("uid").asText().equals(uid) && owner.path("controller").asBoolean()) return true;
        return false;
    }
    private String safeReason(String reason) { return reason.matches("[A-Za-z]{0,80}") ? reason : "Other"; }
}
