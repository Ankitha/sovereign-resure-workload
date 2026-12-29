package com.sovereignrescue.orders.disruption;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory registry of locally-injected dependency-failure overrides.
 *
 * <p>This is what lets every failure scenario in this repo be shown over
 * plain HTTP, without a live Kubernetes cluster: instead of applying a real
 * {@code NetworkPolicy} or revoking real RBAC, a demo can call {@code POST
 * /admin/disruption-overrides/{id}} to make {@link
 * com.sovereignrescue.orders.boundary.DependencyProbeService} report that
 * dependency as unreachable (or force it reachable again), and every
 * consumer that reads through the probe -- {@code GET /dependencies}, the
 * {@code sovereignBoundary} readiness indicator, and every
 * {@code /recovery/*} endpoint -- reacts exactly as it would to a real
 * disruption.
 *
 * <p>Overrides are held only in memory and are cleared on restart; this is a
 * demo/showcase aid, not a replacement for the real, live k8s-level scenarios
 * under {@code scenarios/*.yaml}.
 */
@Service
public class DisruptionOverrideService {

    private final Map<String, DisruptionOverride> overrides = new ConcurrentHashMap<>();

    public DisruptionOverride apply(String dependencyId, boolean reachable, String observation, String note) {
        String resolvedObservation = (observation == null || observation.isBlank())
                ? (reachable ? "simulated-restored" : "simulated-unreachable")
                : observation;
        DisruptionOverride override = new DisruptionOverride(dependencyId, reachable, resolvedObservation, note, Instant.now());
        overrides.put(dependencyId, override);
        return override;
    }

    public boolean clear(String dependencyId) {
        return overrides.remove(dependencyId) != null;
    }

    public void clearAll() {
        overrides.clear();
    }

    public Optional<DisruptionOverride> find(String dependencyId) {
        return Optional.ofNullable(overrides.get(dependencyId));
    }

    public Collection<DisruptionOverride> all() {
        return List.copyOf(overrides.values());
    }
}
