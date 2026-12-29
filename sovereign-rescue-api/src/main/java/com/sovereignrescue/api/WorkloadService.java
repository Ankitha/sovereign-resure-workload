package com.sovereignrescue.api;

import org.springframework.stereotype.Service;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import static com.sovereignrescue.api.Models.*;
import static com.sovereignrescue.api.EvidenceSupport.*;

@Service
public class WorkloadService {
    private final ManifestInspector inspector;
    private final MetadataStore store;
    private final KubectlClient kubectl;
    private final LiveRunner live;
    private final AdvisorService advisor;
    private final DeterministicAnalyzer analyzer;
    private final Map<String, ReentrantLock> runLocks = new ConcurrentHashMap<>();
    public WorkloadService(ManifestInspector inspector, MetadataStore store, KubectlClient kubectl,
                           LiveRunner live, AdvisorService advisor, DeterministicAnalyzer analyzer) {
        this.inspector = inspector; this.store = store; this.kubectl = kubectl; this.live = live;
        this.advisor = advisor; this.analyzer = analyzer;
    }
    private Inspection inspect(ImportRequest request) {
        String source = sourceKind(request.source());
        boolean offlineCluster = request.clusterId() == null || request.clusterId().isBlank()
                || request.clusterId().equals("static");
        if (!offlineCluster)
            kubectl.cluster(request.clusterId(), request.namespace());
        if (source.equals("cluster") && "static".equals(request.clusterId()))
            throw ApiException.bad("Existing Cluster Objects requires a configured clusterId; static is reserved for offline rendered-manifest imports");
        if (Set.of("helm", "git").contains(source)
                && (request.reference() == null || request.reference().isBlank()))
            throw ApiException.bad("Helm/Git imports require reference metadata and supplied rendered YAML");
        if (request.reference() != null && request.reference().contains("://")) {
            try {
                URI reference = URI.create(request.reference());
                if (reference.getUserInfo() != null || reference.getQuery() != null)
                    throw ApiException.bad("Reference metadata must not contain credentials or query tokens");
            } catch (IllegalArgumentException e) { throw ApiException.bad("Invalid reference metadata"); }
        }
        String manifest = source.equals("cluster")
                ? kubectl.discover(request.clusterId(), request.namespace(), request.reference()) : request.manifest();
        Inspection inspection = inspector.inspect(manifest, request.namespace());
        if (source.equals("cluster")) {
            List<String> warnings = new ArrayList<>(inspection.discovery().warnings());
            warnings.add("Cluster import reads one exact Deployment and selector-matching Services; discovers its declared references, not all transitive or runtime dependencies");
            return new Inspection(new Discovery(inspection.discovery().dependencies(), warnings), inspection.selection());
        }
        return inspection;
    }
    private String sourceKind(String source) {
        return switch (source) {
            case "Deployment YAML", "yaml" -> "yaml";
            case "Helm Chart", "helm" -> "helm";
            case "Git Repo", "git" -> "git";
            case "Existing Cluster Objects", "cluster" -> "cluster";
            default -> throw ApiException.bad("Unsupported import source");
        };
    }
    public Discovery discover(ImportRequest request) { return inspect(request).discovery(); }
    public Workload create(ImportRequest request) {
        Inspection inspection = inspect(request);
        Workload workload = new Workload(UUID.randomUUID().toString(), request.name(), request.namespace(),
                request.clusterId(), request.owner(), request.environment(), request.criticality(),
                request.rtoSeconds(), request.rpoSeconds(), request.source(), inspection.discovery().dependencies(),
                inspection.discovery().warnings(), "UNVALIDATED", Instant.now().toString());
        store.save(new StoredWorkload(workload, inspection.selection(), request.reference()));
        return workload;
    }
    public Run start(String workloadId, RunRequest request) {
        StoredWorkload stored = store.workload(workloadId);
        if (request.mode().equals("live")) live.guard(stored, request.approved());
        Run run = new Run();
        run.id = UUID.randomUUID().toString();
        run.workloadId = workloadId;
        run.mode = request.mode();
        run.status = "RUNNING";
        run.phase = "BASELINE";
        run.startedAt = Instant.now().toString();
        baseline(stored.workload(), run);
        run.scores = new Scores(score(run.evidence), score(run.evidence), null);
        store.save(run);
        if (request.mode().equals("live")) executeLive(stored, run, request.approved(), false, null);
        else simulate(stored.workload(), run, false);
        return run;
    }
    private void baseline(Workload workload, Run run) {
        for (Dependency dependency : workload.dependencies()) {
            // The requirement is the evidence ledger's headline, so it has to name the
            // thing a reader can act on. Keep the opaque id in the detail payload.
            run.evidence.add(evidence(run, "Boundary of " + dependency.type() + " " + dependency.name(),
                    "Static declaration: " + dependency.type() + " " + dependency.name() + " boundary " + dependency.boundary(),
                    dependency.boundary().equals("unknown") ? "UNKNOWN" : "PASS", "static", 40,
                    "dependencyId=" + dependency.id() + ";boundary=" + dependency.boundary()));
        }
        // These two keys are also written by LiveRunner; score() keeps one latest
        // observation per requirement, so the strings must match exactly or a live
        // PASS would not supersede the baseline UNKNOWN.
        run.evidence.add(evidence(run, "recovery-demonstrated", "No observed failure/recovery exercise yet", "UNKNOWN", "static", 0, "{}"));
        run.evidence.add(evidence(run, "application-data-integrity", "No application transactions, restore tests or data-integrity checks supplied", "UNKNOWN", "static", 0, "{}"));
        event(run, "info", "Static baseline recorded", "Readiness is requirement pass ratio, not a certification. Unknowns count as not passed.");
    }
    private void simulate(Workload workload, Run run, boolean retest) {
        run.phase = retest ? "SIMULATED_RETEST" : "SIMULATION";
        store.save(run);
        for (Dependency dependency : workload.dependencies()) {
            boolean atRisk = dependency.type().equals("image") || dependency.boundary().equals("external");
            run.evidence.add(evidence(run, "Continuity of " + dependency.type() + " " + dependency.name(),
                    atRisk ? "Hypothesis: unavailable upstream dependency can prevent startup; not a cluster observation"
                            : "Continuity cannot be established from a declaration; no runtime observation",
                    atRisk ? "FAIL" : "UNKNOWN", "simulation", atRisk ? 60 : 20,
                    "dependencyId=" + dependency.id() + ";assumption=upstream-unavailable;observed=false"));
        }
        run.status = "SIMULATED";
        run.phase = "COMPLETE";
        run.finishedAt = Instant.now().toString();
        Score result = score(run.evidence);
        run.scores = new Scores(run.scores.before(), retest ? run.scores.after() : result, retest ? result : null);
        event(run, "warning", retest ? "Simulation retested" : "Simulation completed",
                "No Kubernetes commands executed, no recovery verified, no RTO/RPO proven; no automatic score uplift.");
        store.save(run);
    }
    public Run advise(String workloadId, String runId) {
        ReentrantLock lock = lock(runId);
        try {
            Run run = completed(workloadId, runId);
            String previousPhase = run.phase;
            run.phase = "ADVISOR_PENDING";
            event(run, "info", "Advisor request started", "Waiting for configured local Ollama; no cluster changes or score changes.");
            store.save(run);
            try {
                run.advisor = advisor.advise(run);
                event(run, "info", "Ollama advisory generated", "Evidence ID citations validated; advice is untrusted and never executed automatically.");
                return run;
            } catch (ApiException e) {
                event(run, "warning", "Advisor request failed", e.getMessage());
                throw e;
            } finally {
                run.phase = previousPhase;
                store.save(run);
            }
        } finally { lock.unlock(); }
    }
    public Run analyze(String workloadId, String runId) {
        ReentrantLock lock = lock(runId);
        try {
            Run run = completed(workloadId, runId);
            run.advisor = analyzer.analyze(store.workload(workloadId).workload(), run);
            event(run, "info", "Rule-based analysis generated",
                    "Derived from this run's recorded evidence inside the boundary. No model was called and no score changed.");
            store.save(run);
            return run;
        } finally { lock.unlock(); }
    }
    public Run retest(String workloadId, String runId, RetestRequest request) {
        if (!request.approved()) throw new ApiException(403, "Explicit approval required for retest");
        ReentrantLock lock = lock(runId);
        try {
            Run run = completed(workloadId, runId);
            if (Set.of("ROLLBACK_FAILED", "INTERRUPTED").contains(run.status))
                throw ApiException.blocked("Reconcile interrupted or rollback-failed target before any retest");
            StoredWorkload stored = store.workload(workloadId);
            if (run.mode.equals("live")) {
                live.guard(stored, request.approved());
                if (request.localImage() == null || request.localImage().isBlank())
                    throw ApiException.bad("Live recovery retest requires approved localImage matching server-configured mapping");
            } else if (request.localImage() != null)
                throw ApiException.bad("Simulation does not apply local images; use an approved live run on a configured non-production target");
            run.finishedAt = null;
            run.status = "RUNNING";
            run.advisor = null;
            store.save(run);
            if (run.mode.equals("live")) executeLive(stored, run, true, true, request.localImage());
            else simulate(stored.workload(), run, true);
            return run;
        } finally { lock.unlock(); }
    }
    private Run completed(String workloadId, String runId) {
        Run run = store.run(workloadId, runId);
        if (run.finishedAt == null) throw ApiException.blocked("Run is still active; poll run detail");
        return run;
    }
    private void executeLive(StoredWorkload workload, Run run, boolean approved, boolean retest, String image) {
        try { live.execute(workload, run, approved, retest, image); }
        catch (ApiException e) {
            if (run.finishedAt == null) {
                run.status = "BLOCKED";
                run.phase = "COMPLETE";
                run.finishedAt = Instant.now().toString();
                event(run, "error", "Live execution blocked", e.getMessage());
                store.save(run);
            }
            throw e;
        }
    }
    private ReentrantLock lock(String id) {
        ReentrantLock lock = runLocks.computeIfAbsent(id, ignored -> new ReentrantLock());
        if (!lock.tryLock()) throw ApiException.blocked("Run operation already in progress");
        return lock;
    }
}
