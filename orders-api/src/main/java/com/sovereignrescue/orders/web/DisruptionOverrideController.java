package com.sovereignrescue.orders.web;

import com.sovereignrescue.orders.disruption.DisruptionOverride;
import com.sovereignrescue.orders.disruption.DisruptionOverrideService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local, demo-safe disruption injection.
 *
 * <p>Lets a person show every failure/disruption scenario in this repo over
 * plain HTTP -- no live Kubernetes cluster, {@code NetworkPolicy} change, or
 * RBAC revocation required -- by overriding what {@link
 * com.sovereignrescue.orders.boundary.DependencyProbeService} reports for one
 * declared dependency id (e.g. {@code container-registry},
 * {@code identity-provider}, {@code telemetry-collector},
 * {@code primary-database}, {@code secret-store}). Every consumer that reads
 * through the probe -- {@code GET /dependencies}, the {@code sovereignBoundary}
 * readiness indicator (and therefore {@code GET /actuator/health/readiness}),
 * and every {@code /recovery/*} endpoint -- reacts exactly as it would to a
 * real disruption, because they all read through the same probe.
 *
 * <p>This is additive to, not a replacement for, the real k8s-level scenarios
 * under {@code scenarios/*.yaml}: those remain the source of truth for a real
 * validation run. This controller exists purely so the same failure chains
 * can be shown quickly, locally, and repeatably with curl.
 */
@RestController
@RequestMapping("/admin/disruption-overrides")
public class DisruptionOverrideController {

    private final DisruptionOverrideService disruptionOverrideService;

    public DisruptionOverrideController(DisruptionOverrideService disruptionOverrideService) {
        this.disruptionOverrideService = disruptionOverrideService;
    }

    public record DisruptionOverrideRequest(boolean reachable, String observation, String note) {
    }

    @GetMapping
    public Collection<DisruptionOverride> list() {
        return disruptionOverrideService.all();
    }

    /**
     * Force a dependency's next probe result. {@code reachable=false}
     * simulates a disruption (network block, DNS blackhole, RBAC revocation,
     * ...); {@code reachable=true} simulates it being restored, independent
     * of whether it is actually reachable.
     */
    @PostMapping("/{dependencyId}")
    public DisruptionOverride apply(@PathVariable String dependencyId, @RequestBody DisruptionOverrideRequest request) {
        return disruptionOverrideService.apply(dependencyId, request.reachable(), request.observation(), request.note());
    }

    @DeleteMapping("/{dependencyId}")
    public ResponseEntity<Map<String, Object>> clear(@PathVariable String dependencyId) {
        boolean removed = disruptionOverrideService.clear(dependencyId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dependencyId", dependencyId);
        body.put("cleared", removed);
        return ResponseEntity.ok(body);
    }

    @DeleteMapping
    public Map<String, Object> clearAll() {
        disruptionOverrideService.clearAll();
        return Map.of("cleared", "all");
    }
}
