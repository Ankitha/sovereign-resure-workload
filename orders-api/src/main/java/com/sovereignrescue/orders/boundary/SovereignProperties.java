package com.sovereignrescue.orders.boundary;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Declarative description of everything this workload depends on and where
 * each dependency sits relative to the sovereign boundary.
 *
 * <p>This is the contract the Sovereign Rescue dependency graph is built from.
 * The workload never hides a dependency: if it is not declared here it must
 * not be called at runtime.
 */
@ConfigurationProperties(prefix = "sovereign")
@Getter
@Setter
public class SovereignProperties {

    private Boundary boundary = new Boundary();
    private Recovery recovery = new Recovery();
    private Probe probe = new Probe();
    private List<Dependency> dependencies = new ArrayList<>();
    private boolean failReadinessOnCriticalRunDependency = false;

    @Getter
    @Setter
    public static class Boundary {
        private String id = "sovereign-a";
        private String region = "local";
    }

    @Getter
    @Setter
    public static class Recovery {
        private int rtoSeconds = 300;
        private String operatorServiceAccount = "unknown";
    }

    @Getter
    @Setter
    public static class Probe {
        private int timeoutMs = 2000;
    }

    /**
     * A single declared dependency.
     *
     * @see DependencyProbeService for how each field turns into evidence.
     */
    @Getter
    @Setter
    public static class Dependency {
        /** Stable identifier; must match the node id in the dependency graph. */
        private String id;
        private String displayName;
        /** artifact-store | package-feed | identity | monitoring | datastore | key-store */
        private String type;
        /** sovereign | external | unknown */
        private String location = "unknown";
        /** HTTP endpoint used for the liveness probe. Blank means "not probeable". */
        private String endpoint = "";
        /** Any of: run, observe, rebuild, recover */
        private List<String> criticalFor = new ArrayList<>();
        /** Id of an in-boundary dependency that can substitute for this one. */
        private String fallback = "";

        public boolean crossesBoundary() {
            return "external".equalsIgnoreCase(location);
        }

        public boolean hasFallback() {
            return fallback != null && !fallback.isBlank();
        }

        public boolean isCriticalFor(String job) {
            return criticalFor != null && criticalFor.contains(job);
        }
    }
}
