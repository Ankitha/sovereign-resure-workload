package com.sovereignrescue.api;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.sovereignrescue.api.Models.*;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final WorkloadService service;
    private final MetadataStore store;
    private final RescueProperties properties;
    public ApiController(WorkloadService service, MetadataStore store, RescueProperties properties) {
        this.service = service; this.store = store; this.properties = properties;
    }
    public record ClusterView(String id, String name, List<String> namespaces) {}
    @GetMapping("/clusters")
    public ResponseEntity<List<ClusterView>> clusters() {
        List<ClusterView> clusters = properties.getClusters().stream()
                .filter(c -> !"static".equals(c.id()))
                .map(c -> new ClusterView(c.id(), c.name(), c.namespaces())).toList();
        return ResponseEntity.ok().header("X-Configuration-Guidance",
                clusters.isEmpty() ? "No clusters configured. Set rescue.clusters with id, name, context and namespaces; see service README."
                        : "Configured allowlist only; connectivity not inferred. Cluster reads and live execution are separately gated.")
                .body(clusters);
    }
    @GetMapping("/workloads") public List<Workload> workloads() { return store.workloads(); }
    @PostMapping("/workloads") public ResponseEntity<Workload> create(@Valid @RequestBody ImportRequest request) {
        return ResponseEntity.status(201).body(service.create(request));
    }
    @PostMapping("/discovery") public Discovery discovery(@Valid @RequestBody ImportRequest request) { return service.discover(request); }
    @GetMapping("/workloads/{id}/runs") public List<Run> runs(@PathVariable String id) { return store.runs(id); }
    @PostMapping("/workloads/{id}/runs") public Run start(@PathVariable String id, @Valid @RequestBody RunRequest request) { return service.start(id, request); }
    @GetMapping("/workloads/{id}/runs/{runId}") public Run run(@PathVariable String id, @PathVariable String runId) { return store.run(id, runId); }
    @PostMapping("/workloads/{id}/runs/{runId}/advisor") public Run advisor(@PathVariable String id, @PathVariable String runId) { return service.advise(id, runId); }
    @PostMapping("/workloads/{id}/runs/{runId}/analysis") public Run analysis(@PathVariable String id, @PathVariable String runId) { return service.analyze(id, runId); }
    @PostMapping("/workloads/{id}/runs/{runId}/retest") public Run retest(@PathVariable String id, @PathVariable String runId,
            @Valid @RequestBody RetestRequest request) { return service.retest(id, runId, request); }
}
