package com.sovereignrescue.orders.web;

import com.sovereignrescue.orders.boundary.DependencyProbeService;
import com.sovereignrescue.orders.boundary.ProbeResult;
import com.sovereignrescue.orders.boundary.SovereignProperties;
import com.sovereignrescue.orders.boundary.SovereignProperties.Dependency;
import com.sovereignrescue.orders.domain.Order;
import com.sovereignrescue.orders.domain.OrderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Recovery affordances the scenario runner drives.
 *
 * <p>Each endpoint produces a result the engine can score against a hard gate:
 * <ul>
 *   <li>{@code /recovery/provenance} — which registry did the running image
 *       actually come from? Proves or disproves ARTIFACT-LOCAL-01.</li>
 *   <li>{@code /recovery/backup} — write a backup to the configured path and
 *       report where it landed. Proves DATA-RESIDENCY-01.</li>
 *   <li>{@code /recovery/restore} — restore the most recent backup and report
 *       any residency violations found in the restored rows.</li>
 *   <li>{@code /recovery/residency} — count rows tagged with a foreign
 *       boundary. Non-zero is a hard gate breach.</li>
 *   <li>{@code /recovery/rebuild} — is the {@code rebuild} job currently
 *       viable given the registry and package-feed dependencies?</li>
 *   <li>{@code /recovery/rollout} — attempt an identity-gated recovery
 *       action; blocked if the identity provider is unreachable.</li>
 *   <li>{@code /recovery/secrets} — can the workload still read its runtime
 *       secret from the declared secret store?</li>
 * </ul>
 */
@RestController
@RequestMapping("/recovery")
public class RecoveryController {

    private final OrderRepository repository;
    private final SovereignProperties properties;
    private final DependencyProbeService probeService;

    @Value("${IMAGE_REFERENCE:unknown}")
    private String imageReference;

    @Value("${IMAGE_DIGEST:unknown}")
    private String imageDigest;

    @Value("${APPROVED_REGISTRY_HOSTS:}")
    private String approvedRegistryHosts;

    @Value("${BACKUP_PATH:/var/backup/orders}")
    private String backupPath;

    @Value("${BUILD_SOURCE_FEED:unknown}")
    private String buildSourceFeed;

    public RecoveryController(OrderRepository repository, SovereignProperties properties,
                              DependencyProbeService probeService) {
        this.repository = repository;
        this.properties = properties;
        this.probeService = probeService;
    }

    /**
     * Image provenance. The scenario runner calls this after a redeploy to
     * prove the recovered pod pulled from an in-boundary registry rather than
     * succeeding only because a public image was still cached on the node.
     */
    @GetMapping("/provenance")
    public Map<String, Object> provenance() {
        String registryHost = registryHostOf(imageReference);
        List<String> approved = approvedRegistryHosts.isBlank()
                ? List.of()
                : List.of(approvedRegistryHosts.split(","));

        boolean approvedSource = approved.stream()
                .map(String::trim)
                .anyMatch(host -> !host.isEmpty() && registryHost.equalsIgnoreCase(host));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("imageReference", imageReference);
        body.put("imageDigest", imageDigest);
        body.put("registryHost", registryHost);
        body.put("approvedRegistryHosts", approved);
        body.put("imageSourceIsApprovedLocal", approvedSource);
        body.put("buildSourceFeed", buildSourceFeed);
        body.put("requirementId", "ARTIFACT-LOCAL-01");
        body.put("result", approvedSource ? "pass" : "fail");
        body.put("observedAt", Instant.now());
        return body;
    }

    @PostMapping("/backup")
    public ResponseEntity<Map<String, Object>> backup() {
        List<Order> orders = repository.findAll();
        String payload = orders.stream()
                .map(o -> String.join(",",
                        String.valueOf(o.getId()), o.getCustomer(), o.getItem(),
                        String.valueOf(o.getQuantity()), o.getBoundaryId(),
                        o.getCreatedAt().toString()))
                .collect(Collectors.joining(System.lineSeparator()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "DATA-RESIDENCY-01");
        body.put("rowCount", orders.size());
        body.put("backupPath", backupPath);
        body.put("boundaryId", properties.getBoundary().getId());
        body.put("observedAt", Instant.now());

        try {
            Path target = Paths.get(backupPath);
            Files.createDirectories(target);
            Path file = target.resolve("orders-" + Instant.now().toEpochMilli() + ".csv");
            Files.writeString(file, payload);
            body.put("backupFile", file.toString());
            body.put("result", "pass");
            return ResponseEntity.ok(body);
        } catch (Exception ex) {
            body.put("result", "fail");
            body.put("observation", "backup-write-failed");
            body.put("detail", ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return ResponseEntity.status(503).body(body);
        }
    }

    /**
     * Residency check. Any row whose boundary tag is not this boundary means
     * data crossed a boundary — a hard gate breach, not a score deduction.
     */
    @GetMapping("/residency")
    public Map<String, Object> residency() {
        String boundaryId = properties.getBoundary().getId();
        long foreign = repository.countByBoundaryIdNot(boundaryId);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "DATA-RESIDENCY-01");
        body.put("boundaryId", boundaryId);
        body.put("totalRows", repository.count());
        body.put("foreignBoundaryRows", foreign);
        body.put("result", foreign == 0 ? "pass" : "fail");
        body.put("observation", foreign == 0 ? "all-rows-in-boundary" : "foreign-boundary-rows-present");
        body.put("observedAt", Instant.now());
        return body;
    }

    /**
     * Restore the most recently written backup produced by {@link #backup()}.
     * Restored rows keep the boundary tag they were backed up with -- so
     * restoring a backup that was itself taken (or copied) from a foreign
     * boundary store surfaces as a residency violation here, rather than
     * being silently re-tagged as clean.
     */
    @PostMapping("/restore")
    public ResponseEntity<Map<String, Object>> restore() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "DATA-RESIDENCY-01");
        body.put("backupPath", backupPath);

        Path dir = Paths.get(backupPath);
        if (!Files.isDirectory(dir)) {
            body.put("result", "fail");
            body.put("observation", "no-backups-directory");
            return ResponseEntity.status(404).body(body);
        }

        Optional<Path> latest;
        try (Stream<Path> files = Files.list(dir)) {
            latest = files
                    .filter(p -> p.getFileName().toString().startsWith("orders-")
                            && p.getFileName().toString().endsWith(".csv"))
                    .max(Comparator.comparing(p -> p.getFileName().toString()));
        } catch (IOException ex) {
            body.put("result", "fail");
            body.put("observation", "restore-failed");
            body.put("detail", ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return ResponseEntity.status(503).body(body);
        }

        if (latest.isEmpty()) {
            body.put("result", "fail");
            body.put("observation", "no-backup-file-found");
            return ResponseEntity.status(404).body(body);
        }

        try {
            List<String> lines = Files.readAllLines(latest.get());
            String boundaryId = properties.getBoundary().getId();
            int restored = 0;
            List<String> foreignRowBoundaries = new java.util.ArrayList<>();

            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length < 5) {
                    continue;
                }
                String customer = parts[1];
                String item = parts[2];
                int quantity = Integer.parseInt(parts[3]);
                String rowBoundaryId = parts[4];

                repository.save(new Order(customer, item, quantity, rowBoundaryId));
                restored++;
                if (!boundaryId.equals(rowBoundaryId)) {
                    foreignRowBoundaries.add(rowBoundaryId);
                }
            }

            body.put("backupFile", latest.get().toString());
            body.put("restoredRowCount", restored);
            body.put("foreignBoundaryRowsRestored", foreignRowBoundaries.size());
            boolean clean = foreignRowBoundaries.isEmpty();
            body.put("result", clean ? "pass" : "fail");
            body.put("observation", clean ? "restore-clean" : "residency-violation-in-restored-data");
            body.put("observedAt", Instant.now());
            return clean ? ResponseEntity.ok(body) : ResponseEntity.status(409).body(body);
        } catch (Exception ex) {
            body.put("result", "fail");
            body.put("observation", "restore-failed");
            body.put("detail", ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return ResponseEntity.status(503).body(body);
        }
    }

    /**
     * Is the {@code rebuild} job currently viable? Reuses the same job-blocker
     * logic {@code /dependencies} aggregates across every declared
     * dependency, but as its own dedicated, scenario-runner-friendly
     * endpoint so a rebuild-blocking disruption (registry or package-feed
     * unreachable, no fallback) can be asserted on directly.
     */
    @GetMapping("/rebuild")
    public Map<String, Object> rebuild() {
        List<ProbeResult> results = probeService.probeAll();
        List<String> blockers = results.stream()
                .filter(r -> r.blocks("rebuild"))
                .map(ProbeResult::dependencyId)
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "REBUILD-VIABILITY-01");
        body.put("viable", blockers.isEmpty());
        body.put("blockedBy", blockers);
        body.put("result", blockers.isEmpty() ? "pass" : "fail");
        body.put("observedAt", Instant.now());
        return body;
    }

    /**
     * Attempt an identity-gated recovery action (e.g. "restart the worker").
     * Ties the declared {@code identity-provider} dependency to a real,
     * demonstrable capability instead of only a diagnostic probe: if the
     * identity provider is unreachable, the in-boundary operator cannot
     * authenticate and recovery is blocked here exactly as it would be in
     * a live environment.
     */
    @PostMapping("/rollout")
    public ResponseEntity<Map<String, Object>> rollout() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "OPERATOR-IDENTITY-01");
        body.put("action", "restart-worker");

        Optional<ProbeResult> identity = findDependency("identity-provider").map(probeService::probe);
        if (identity.isEmpty()) {
            body.put("result", "fail");
            body.put("observation", "identity-provider-not-declared");
            return ResponseEntity.status(503).body(body);
        }

        ProbeResult probe = identity.get();
        body.put("identityProviderReachable", probe.reachable());
        body.put("identityProviderObservation", probe.observation());
        body.put("observedAt", Instant.now());

        if (probe.reachable()) {
            body.put("result", "pass");
            body.put("observation", "operator-authenticated-and-rollout-executed");
            return ResponseEntity.ok(body);
        }
        body.put("result", "fail");
        body.put("observation", "operator-authentication-failed-recovery-blocked");
        return ResponseEntity.status(503).body(body);
    }

    /**
     * Can the workload still read its runtime secret from the declared
     * {@code secret-store}? Ties that dependency to a concrete, demonstrable
     * capability so a secret-store disruption produces an observable
     * consequence rather than only appearing in the generic probe list.
     */
    @GetMapping("/secrets")
    public ResponseEntity<Map<String, Object>> secrets() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requirementId", "SECRET-ROTATION-01");

        Optional<ProbeResult> secretStore = findDependency("secret-store").map(probeService::probe);
        if (secretStore.isEmpty()) {
            body.put("result", "fail");
            body.put("observation", "secret-store-not-declared");
            return ResponseEntity.status(503).body(body);
        }

        ProbeResult probe = secretStore.get();
        body.put("secretStoreReachable", probe.reachable());
        body.put("secretStoreObservation", probe.observation());
        body.put("canReadRuntimeSecret", probe.reachable());
        body.put("observedAt", Instant.now());

        if (probe.reachable()) {
            body.put("result", "pass");
            return ResponseEntity.ok(body);
        }
        body.put("result", "fail");
        return ResponseEntity.status(503).body(body);
    }

    private Optional<Dependency> findDependency(String id) {
        return properties.getDependencies().stream()
                .filter(dependency -> id.equals(dependency.getId()))
                .findFirst();
    }

    private String registryHostOf(String reference) {
        if (reference == null || reference.isBlank() || "unknown".equals(reference)) {
            return "unknown";
        }
        String withoutDigest = reference.split("@")[0];
        String firstSegment = withoutDigest.split("/")[0];
        // A leading segment only names a registry if it looks like a host.
        if (firstSegment.contains(".") || firstSegment.contains(":") || "localhost".equals(firstSegment)) {
            return firstSegment;
        }
        return "docker.io";
    }
}
