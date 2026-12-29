package com.sovereignrescue.clonerecovery.web;

import com.sovereignrescue.clonerecovery.model.WorkflowRun;
import com.sovereignrescue.clonerecovery.web.dto.ApprovalRequest;
import com.sovereignrescue.clonerecovery.web.dto.AutomatedRunRequest;
import com.sovereignrescue.clonerecovery.web.dto.CaptureRequest;
import com.sovereignrescue.clonerecovery.workflow.CloneRecoveryOrchestrator;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;

/**
 * REST facade for the eight-stage clone-based recovery workflow. Every endpoint here is thin
 * plumbing over one {@link CloneRecoveryOrchestrator} stage method -- all business logic and
 * every gate (similarity, safety, human approval) lives in the orchestrator and the services it
 * delegates to, not in this controller.
 */
@RestController
@RequestMapping("/api/clone-recovery")
public class WorkflowController {

    private final CloneRecoveryOrchestrator orchestrator;
    private final String defaultManifestDirectory;

    public WorkflowController(
            CloneRecoveryOrchestrator orchestrator,
            @Value("${clone-recovery.default-manifest-directory:../../k8s/base}") String defaultManifestDirectory) {
        this.orchestrator = orchestrator;
        this.defaultManifestDirectory = defaultManifestDirectory;
    }

    @PostMapping("/runs")
    public ResponseEntity<WorkflowRun> createRun() {
        return ResponseEntity.status(HttpStatus.CREATED).body(orchestrator.createRun());
    }

    @GetMapping("/runs")
    public Collection<WorkflowRun> listRuns() {
        return orchestrator.listRuns();
    }

    @GetMapping("/runs/{runId}")
    public WorkflowRun getRun(@PathVariable String runId) {
        return orchestrator.get(runId);
    }

    @PostMapping("/runs/{runId}/capture")
    public WorkflowRun capture(@PathVariable String runId, @Valid @RequestBody CaptureRequest request) {
        String dir = request.manifestDirectory() != null ? request.manifestDirectory() : defaultManifestDirectory;
        return orchestrator.capture(runId, resolve(dir), request.applicationId());
    }

    @PostMapping("/runs/{runId}/clone")
    public WorkflowRun clone(@PathVariable String runId) {
        return orchestrator.createClone(runId);
    }

    @PostMapping("/runs/{runId}/similarity")
    public WorkflowRun checkSimilarity(@PathVariable String runId) {
        return orchestrator.checkSimilarity(runId);
    }

    @PostMapping("/runs/{runId}/baseline")
    public WorkflowRun runBaseline(@PathVariable String runId) {
        return orchestrator.runBaseline(runId);
    }

    @PostMapping("/runs/{runId}/safety")
    public WorkflowRun runSafetyChecks(@PathVariable String runId) {
        return orchestrator.runSafetyChecks(runId);
    }

    @PostMapping("/runs/{runId}/approve-test")
    public WorkflowRun approveTest(@PathVariable String runId, @Valid @RequestBody ApprovalRequest request) {
        return orchestrator.approveTest(runId, request.approver(), request.note());
    }

    @PostMapping("/runs/{runId}/test")
    public WorkflowRun runTest(@PathVariable String runId) {
        return orchestrator.runRecoveryTest(runId);
    }

    @PostMapping("/runs/{runId}/evaluate")
    public WorkflowRun evaluate(@PathVariable String runId) {
        return orchestrator.evaluate(runId);
    }

    @PostMapping("/runs/{runId}/suggest-fix")
    public WorkflowRun suggestFix(@PathVariable String runId) {
        return orchestrator.suggestFix(runId);
    }

    @PostMapping("/runs/{runId}/approve-fix")
    public WorkflowRun approveFix(@PathVariable String runId, @Valid @RequestBody ApprovalRequest request) {
        return orchestrator.approveFix(runId, request.approver(), request.note());
    }

    @PostMapping("/runs/{runId}/retest")
    public WorkflowRun retest(@PathVariable String runId) {
        return orchestrator.retest(runId);
    }

    @PostMapping("/runs/{runId}/report")
    public WorkflowRun sealAndReport(@PathVariable String runId) {
        return orchestrator.sealAndReport(runId);
    }

    /** Convenience: runs all eight stages automatically for a quick end-to-end demo. */
    @PostMapping("/runs/automated")
    public WorkflowRun runAutomated(@Valid @RequestBody AutomatedRunRequest request) {
        String dir = request.manifestDirectory() != null ? request.manifestDirectory() : defaultManifestDirectory;
        return orchestrator.runAutomated(resolve(dir), request.applicationId(), request.approver());
    }

    private Path resolve(String dir) {
        return Paths.get(dir).toAbsolutePath().normalize();
    }
}
