package com.sovereignrescue.orders.web;

import com.sovereignrescue.orders.boundary.DependencyProbeService;
import com.sovereignrescue.orders.boundary.ProbeResult;
import com.sovereignrescue.orders.boundary.SovereignProperties;
import com.sovereignrescue.orders.evidence.EvidenceRecord;
import com.sovereignrescue.orders.evidence.EvidenceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The introspection surface Sovereign Rescue consumes.
 *
 * <p><b>/dependencies</b> — live probe of every declared dependency. This is
 * how the engine discovers that a dependency the architecture diagram calls
 * "internal" is in fact reachable across the boundary.
 *
 * <p><b>/evidence</b> — the append-only ledger of sealed observations.
 *
 * <p><b>/boundary</b> — the static self-declaration, used to compare what the
 * workload claims against what the probe actually finds.
 */
@RestController
public class DependencyController {

    private final DependencyProbeService probeService;
    private final EvidenceService evidenceService;
    private final SovereignProperties properties;

    public DependencyController(DependencyProbeService probeService,
                                EvidenceService evidenceService,
                                SovereignProperties properties) {
        this.probeService = probeService;
        this.evidenceService = evidenceService;
        this.properties = properties;
    }

    @GetMapping("/dependencies")
    public Map<String, Object> dependencies() {
        List<ProbeResult> results = probeService.probeAll();
        List<EvidenceRecord> evidence = evidenceService.record(results);

        List<ProbeResult> violations = results.stream()
                .filter(ProbeResult::isActiveBoundaryViolation)
                .toList();

        Map<String, Object> blockedJobs = new LinkedHashMap<>();
        for (String job : List.of("run", "observe", "rebuild", "recover")) {
            List<String> blockers = results.stream()
                    .filter(r -> r.blocks(job))
                    .map(ProbeResult::dependencyId)
                    .toList();
            blockedJobs.put(job, Map.of(
                    "viable", blockers.isEmpty(),
                    "blockedBy", blockers));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workload", "orders-api");
        body.put("boundaryId", properties.getBoundary().getId());
        body.put("region", properties.getBoundary().getRegion());
        body.put("operatorServiceAccount", properties.getRecovery().getOperatorServiceAccount());
        body.put("rtoSeconds", properties.getRecovery().getRtoSeconds());
        body.put("observedAt", Instant.now());
        body.put("dependencies", results);
        body.put("activeBoundaryViolations", violations.stream().map(ProbeResult::dependencyId).toList());
        body.put("jobViability", blockedJobs);
        body.put("evidence", evidence);
        return body;
    }

    @GetMapping("/evidence")
    public Map<String, Object> evidence() {
        List<EvidenceRecord> ledger = evidenceService.ledger();
        return Map.of(
                "workload", "orders-api",
                "count", ledger.size(),
                "records", ledger);
    }

    @GetMapping("/boundary")
    public Map<String, Object> boundary() {
        return Map.of(
                "boundary", properties.getBoundary(),
                "recovery", properties.getRecovery(),
                "declaredDependencies", properties.getDependencies());
    }
}
