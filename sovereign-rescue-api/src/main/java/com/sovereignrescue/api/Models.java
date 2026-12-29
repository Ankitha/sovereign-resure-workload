package com.sovereignrescue.api;

import java.util.*;
import jakarta.validation.constraints.*;

public final class Models {
    private Models() {}
    public record ImportRequest(
            @NotBlank @Size(max=120) String name,
            @NotBlank @Pattern(regexp="[a-z0-9]([-a-z0-9]*[a-z0-9])?") @Size(max=63) String namespace,
            @Size(max=120) String clusterId, @Size(max=120) String owner,
            @Size(max=80) String environment, @Size(max=80) String criticality,
            @Min(0) @Max(604800) Integer rtoSeconds, @Min(0) @Max(604800) Integer rpoSeconds,
            @NotBlank @Pattern(regexp="Deployment YAML|Helm Chart|Git Repo|Existing Cluster Objects|yaml|helm|git|cluster") String source,
            @Size(max=1000000) String manifest, @Size(max=2000) String reference) {}
    public record RunRequest(@NotBlank @Pattern(regexp="simulation|live") String mode, boolean approved) {}
    public record RetestRequest(boolean approved, @Size(max=500) String localImage) {}
    public record Dependency(String id, String name, String type, String boundary,
                             boolean critical, String detail) {}
    public record Discovery(List<Dependency> dependencies, List<String> warnings) {}
    public record Selection(String deployment, List<String> containers) {}
    public record Inspection(Discovery discovery, Selection selection) {}
    public record Workload(String id, String name, String namespace, String clusterId, String owner,
                           String environment, String criticality, Integer rtoSeconds, Integer rpoSeconds,
                           String source, List<Dependency> dependencies, List<String> warnings,
                           String status, String createdAt) {
        public Workload withStatus(String value) {
            return new Workload(id, name, namespace, clusterId, owner, environment, criticality,
                    rtoSeconds, rpoSeconds, source, dependencies, warnings, value, createdAt);
        }
    }
    public record StoredWorkload(Workload workload, Selection selection, String reference) {}
    public record Event(String timestamp, String severity, String message, String details) {}
    public record Evidence(String id, String requirement, String observation, String result, String source,
                           int confidence, String timestamp, String hash, String raw,
                           List<String> policyReferences, String expiresAt, String runId) {}
    public record Score(int readiness, int confidence) {}
    public record Scores(Score before, Score after, Score retest) {}
    public record Advisor(String source, String rootCause, List<String> failureChain, String businessImpact,
                          List<String> actions, List<String> evidenceReferences, List<String> retestPlan,
                          String riskReduction) {}
    public static class Run {
        public String id;
        public String workloadId;
        public String mode;
        public String status;
        public String phase;
        public String startedAt;
        public String finishedAt;
        public List<Event> events = new ArrayList<>();
        public List<Evidence> evidence = new ArrayList<>();
        public Scores scores = new Scores(new Score(0, 0), new Score(0, 0), null);
        public Advisor advisor;
        public Run() {}
    }
}
