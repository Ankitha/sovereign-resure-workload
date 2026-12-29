package com.sovereignrescue.clonerecovery.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sovereignrescue.clonerecovery.capture.CaptureService;
import com.sovereignrescue.clonerecovery.clone.CloneFactory;
import com.sovereignrescue.clonerecovery.evaluation.EvaluationService;
import com.sovereignrescue.clonerecovery.exception.InvalidRunStateException;
import com.sovereignrescue.clonerecovery.exception.SafetyCheckFailedException;
import com.sovereignrescue.clonerecovery.exception.SimilarityBlockedException;
import com.sovereignrescue.clonerecovery.model.ApplicationSnapshot;
import com.sovereignrescue.clonerecovery.model.Approval;
import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.Decision;
import com.sovereignrescue.clonerecovery.model.EvaluationResult;
import com.sovereignrescue.clonerecovery.model.FinalReport;
import com.sovereignrescue.clonerecovery.model.FixSuggestion;
import com.sovereignrescue.clonerecovery.model.RecoveryTestResult;
import com.sovereignrescue.clonerecovery.model.RunStatus;
import com.sovereignrescue.clonerecovery.model.SafetyCheckResult;
import com.sovereignrescue.clonerecovery.model.SimilarityReport;
import com.sovereignrescue.clonerecovery.model.WorkflowRun;
import com.sovereignrescue.clonerecovery.recovery.FixApplier;
import com.sovereignrescue.clonerecovery.recovery.RecoveryTestService;
import com.sovereignrescue.clonerecovery.report.EvidenceSealingService;
import com.sovereignrescue.clonerecovery.report.ReportGeneratorService;
import com.sovereignrescue.clonerecovery.safety.ApprovalGateService;
import com.sovereignrescue.clonerecovery.safety.SafetyCheckService;
import com.sovereignrescue.clonerecovery.similarity.SimilarityService;
import com.sovereignrescue.clonerecovery.suggestion.AiSuggestionService;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The single facade that ties every stage together in order, delegating each stage's actual
 * work to its own dedicated service (capture / clone / similarity / safety / recovery /
 * evaluation / suggestion / report). This class owns stage sequencing and the gates between
 * stages; it owns no domain logic of its own.
 */
@Service
public class CloneRecoveryOrchestrator {

    private final RunRepository repository;
    private final CaptureService captureService;
    private final CloneFactory cloneFactory;
    private final SimilarityService similarityService;
    private final SafetyCheckService safetyCheckService;
    private final ApprovalGateService approvalGateService;
    private final RecoveryTestService recoveryTestService;
    private final EvaluationService evaluationService;
    private final AiSuggestionService aiSuggestionService;
    private final FixApplier fixApplier;
    private final EvidenceSealingService evidenceSealingService;
    private final ReportGeneratorService reportGeneratorService;
    private final ObjectMapper objectMapper;

    public CloneRecoveryOrchestrator(
            RunRepository repository, CaptureService captureService, CloneFactory cloneFactory,
            SimilarityService similarityService, SafetyCheckService safetyCheckService,
            ApprovalGateService approvalGateService, RecoveryTestService recoveryTestService,
            EvaluationService evaluationService, AiSuggestionService aiSuggestionService, FixApplier fixApplier,
            EvidenceSealingService evidenceSealingService, ReportGeneratorService reportGeneratorService,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.captureService = captureService;
        this.cloneFactory = cloneFactory;
        this.similarityService = similarityService;
        this.safetyCheckService = safetyCheckService;
        this.approvalGateService = approvalGateService;
        this.recoveryTestService = recoveryTestService;
        this.evaluationService = evaluationService;
        this.aiSuggestionService = aiSuggestionService;
        this.fixApplier = fixApplier;
        this.evidenceSealingService = evidenceSealingService;
        this.reportGeneratorService = reportGeneratorService;
        this.objectMapper = objectMapper;
    }

    public WorkflowRun createRun() {
        WorkflowRun run = new WorkflowRun("run-" + UUID.randomUUID());
        return repository.save(run);
    }

    public WorkflowRun get(String runId) {
        return repository.get(runId);
    }

    public java.util.Collection<WorkflowRun> listRuns() {
        return repository.all();
    }

    /** Stage 1: capture the original application, read-only. */
    public WorkflowRun capture(String runId, Path manifestDir, String applicationId) {
        WorkflowRun run = repository.get(runId);
        run.setOriginalSnapshot(captureService.captureFromManifests(manifestDir, applicationId));
        run.setStatus(RunStatus.CAPTURED);
        run.log("Captured original application '" + applicationId + "' (read-only)");
        return run;
    }

    /** Stage 2: prepare and create the clone. */
    public WorkflowRun createClone(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.CAPTURED);
        run.setCloneSnapshot(cloneFactory.createClone(run.getOriginalSnapshot()));
        run.setStatus(RunStatus.CLONED);
        run.log("Created isolated clone " + run.getCloneSnapshot().cloneId());
        return run;
    }

    /** Stage 3: check similarity before testing. Throws if the clone is blocked. */
    public WorkflowRun checkSimilarity(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.CLONED);
        SimilarityReport report = similarityService.compare(run.getOriginalSnapshot(), run.getCloneSnapshot().snapshot());
        run.setSimilarityReport(report);
        if (!report.passed()) {
            run.setStatus(RunStatus.BLOCKED_SIMILARITY);
            run.log("BLOCKED: similarity check failed: " + report.mismatches());
            throw new SimilarityBlockedException(
                    "Clone is not similar enough to the original: " + report.mismatches());
        }
        run.setStatus(RunStatus.SIMILARITY_CHECKED);
        run.log("Similarity check passed with weighted score " + report.weightedScore());
        return run;
    }

    /**
     * Stage 3.5: capture the "before disruption" baseline evidence/recovery score by running
     * the clone through the real recovery pipeline with a no-op scenario. This lets every
     * consumer compare evidence/recovery scores before disruption, after disruption, and after
     * AI-suggested remediation, all computed by the identical deterministic evaluation logic.
     */
    public WorkflowRun runBaseline(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.SIMILARITY_CHECKED);
        RecoveryTestResult baselineTest = recoveryTestService.runBaselineTest(runId, run.getCloneSnapshot().snapshot());
        run.setBaselineTestResult(baselineTest);
        EvaluationResult baselineEvaluation = evaluationService.evaluate(run.getSimilarityReport(), baselineTest);
        run.setBaselineEvaluation(baselineEvaluation);
        run.setStatus(RunStatus.BASELINE_EVALUATED);
        run.log("Baseline (pre-disruption) evaluation captured: decision=" + baselineEvaluation.decision());
        return run;
    }

    /** Stage 4 (part 1): explicit safety checks, a hard gate. */
    public WorkflowRun runSafetyChecks(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.BASELINE_EVALUATED);
        SafetyCheckResult result = safetyCheckService.run(run.getCloneSnapshot());
        run.setSafetyCheckResult(result);
        if (!result.passed()) {
            run.setStatus(RunStatus.FAILED);
            run.setFailureReason("Safety checks failed: " + result.checks());
            run.log("FAILED: safety checks failed");
            throw new SafetyCheckFailedException("Safety checks failed for run " + runId);
        }
        run.setStatus(RunStatus.AWAITING_TEST_APPROVAL);
        run.log("Safety checks passed; awaiting human approval to run the recovery test");
        return run;
    }

    /** Stage 4 (part 2): the mandatory human approval gate before any disruption runs. */
    public WorkflowRun approveTest(String runId, String approver, String note) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.AWAITING_TEST_APPROVAL);
        run.setTestApproval(approvalGateService.approve(approver, note));
        run.log("Recovery test approved by " + approver);
        return run;
    }

    /** Stage 5: run the recovery test against the clone only. */
    public WorkflowRun runRecoveryTest(String runId) {
        WorkflowRun run = repository.get(runId);
        approvalGateService.requireApproval(run.getTestApproval(), "recovery test");
        RecoveryTestResult result = recoveryTestService.runTest(runId, run.getCloneSnapshot().snapshot());
        run.setFirstTestResult(result);
        run.setStatus(RunStatus.TESTED);
        run.log("Recovery test executed; recovered=" + result.recovered());
        return run;
    }

    /** Stage 6: evaluate the result with deterministic rules only. */
    public WorkflowRun evaluate(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.TESTED);
        EvaluationResult evaluation = evaluationService.evaluate(run.getSimilarityReport(), run.getFirstTestResult());
        run.setFirstEvaluation(evaluation);
        run.setStatus(RunStatus.EVALUATED);
        run.log("Evaluated: decision=" + evaluation.decision());
        if (evaluation.decision() == Decision.PASS) {
            run.setFinalEvaluation(evaluation);
        }
        return run;
    }

    /** Stage 7 (part 1): use AI to suggest a grounded, allowlisted fix. Only meaningful if not already PASS. */
    public WorkflowRun suggestFix(String runId) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.EVALUATED);
        FixSuggestion suggestion = aiSuggestionService.suggest(run.getFirstEvaluation(), run.getFirstTestResult());
        run.setFixSuggestion(suggestion);
        run.setStatus(RunStatus.AWAITING_FIX_APPROVAL);
        run.log("Fix suggested: " + suggestion.action().type());
        return run;
    }

    /** Stage 7 (part 2): the mandatory human approval gate before the fix is applied and retested. */
    public WorkflowRun approveFix(String runId, String approver, String note) {
        WorkflowRun run = repository.get(runId);
        requireStatus(run, RunStatus.AWAITING_FIX_APPROVAL);
        run.setFixApproval(approvalGateService.approve(approver, note));
        run.log("Fix approved by " + approver);
        return run;
    }

    /**
     * Stage 7 (part 3): apply the approved fix to the clone's configuration, then repeat the
     * identical test. The scenario id is taken directly from the first test result so scenario
     * version, network restriction, recovery timeout, health checks, success conditions and
     * scoring rules all stay byte-for-byte identical -- only the approved fix's configuration
     * (applied here, by {@link FixApplier}, and only for the narrow allowlisted action types
     * that require it) is different going into this run.
     */
    public WorkflowRun retest(String runId) {
        WorkflowRun run = repository.get(runId);
        approvalGateService.requireApproval(run.getFixApproval(), "retest");

        ApplicationSnapshot fixedSnapshot = fixApplier.apply(run.getCloneSnapshot().snapshot(), run.getFixSuggestion());
        CloneSnapshot currentClone = run.getCloneSnapshot();
        if (fixedSnapshot != currentClone.snapshot()) {
            java.util.List<String> sanitizationActions = new java.util.ArrayList<>(currentClone.sanitizationActions());
            sanitizationActions.add("Applied approved fix '" + run.getFixSuggestion().action().type()
                    + "' to the clone's dependency configuration ahead of the identical retest");
            run.setCloneSnapshot(new CloneSnapshot(currentClone.cloneId(), currentClone.sourceApplicationId(),
                    fixedSnapshot, currentClone.createdAt(), sanitizationActions));
            run.log("Applied fix '" + run.getFixSuggestion().action().type() + "' to the clone before retest");
        }

        String identicalScenarioId = run.getFirstTestResult().scenarioId();
        RecoveryTestResult result = recoveryTestService.runTest(runId, run.getCloneSnapshot().snapshot(), identicalScenarioId);
        run.setRetestResult(result);
        run.setStatus(RunStatus.RETESTED);
        run.log("Retest executed with identical scenario '" + identicalScenarioId + "'; recovered=" + result.recovered());

        EvaluationResult finalEvaluation = evaluationService.evaluate(run.getSimilarityReport(), result);
        run.setFinalEvaluation(finalEvaluation);
        run.setStatus(RunStatus.FINAL_EVALUATED);
        run.log("Final evaluation after retest: decision=" + finalEvaluation.decision());
        return run;
    }

    /** Stage 8: seal the evidence and produce the final proof report. The clone is discarded; the original was never touched. */
    public WorkflowRun sealAndReport(String runId) {
        WorkflowRun run = repository.get(runId);
        if (run.getFinalEvaluation() == null) {
            throw new IllegalStateException("Run " + runId + " has no final evaluation yet");
        }
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.put("original-snapshot.json", toJson(run.getOriginalSnapshot()));
        artifacts.put("clone-snapshot.json", toJson(run.getCloneSnapshot()));
        artifacts.put("similarity-report.json", toJson(run.getSimilarityReport()));
        if (run.getBaselineTestResult() != null) {
            artifacts.put("baseline-test-result.json", toJson(run.getBaselineTestResult()));
        }
        if (run.getBaselineEvaluation() != null) {
            artifacts.put("baseline-evaluation.json", toJson(run.getBaselineEvaluation()));
        }
        artifacts.put("safety-check-result.json", toJson(run.getSafetyCheckResult()));
        artifacts.put("test-approval.json", toJson(run.getTestApproval()));
        artifacts.put("first-test-result.json", toJson(run.getFirstTestResult()));
        artifacts.put("first-evaluation.json", toJson(run.getFirstEvaluation()));
        if (run.getFixSuggestion() != null) {
            artifacts.put("fix-suggestion.json", toJson(run.getFixSuggestion()));
        }
        if (run.getFixApproval() != null) {
            artifacts.put("fix-approval.json", toJson(run.getFixApproval()));
        }
        if (run.getRetestResult() != null) {
            artifacts.put("retest-result.json", toJson(run.getRetestResult()));
        }
        artifacts.put("final-evaluation.json", toJson(run.getFinalEvaluation()));
        artifacts.put("audit-log.json", toJson(run.getAuditLog()));

        var sealed = evidenceSealingService.seal(artifacts);
        FinalReport report = reportGeneratorService.generate(runId, run.getOriginalSnapshot(),
                run.getSimilarityReport(), run.getBaselineEvaluation(), run.getFinalEvaluation(), sealed);
        run.setFinalReport(report);
        run.setStatus(RunStatus.SEALED);
        run.log("Evidence sealed (" + sealed.packageHash() + "); clone deleted; original was never touched");
        return run;
    }

    /**
     * Convenience end-to-end path for demos: runs every stage automatically, auto-approving
     * both gates as the given approver. Human-in-the-loop callers should instead drive the
     * individual stage methods above (or their REST equivalents) one at a time.
     */
    public WorkflowRun runAutomated(Path manifestDir, String applicationId, String approver) {
        WorkflowRun run = createRun();
        capture(run.getRunId(), manifestDir, applicationId);
        createClone(run.getRunId());
        checkSimilarity(run.getRunId());
        runBaseline(run.getRunId());
        runSafetyChecks(run.getRunId());
        approveTest(run.getRunId(), approver, "Automated end-to-end demo run");
        runRecoveryTest(run.getRunId());
        evaluate(run.getRunId());
        if (run.getFirstEvaluation().decision() != Decision.PASS) {
            suggestFix(run.getRunId());
            approveFix(run.getRunId(), approver, "Automated end-to-end demo run");
            retest(run.getRunId());
        }
        sealAndReport(run.getRunId());
        return run;
    }

    private void requireStatus(WorkflowRun run, RunStatus expected) {
        if (run.getStatus() != expected) {
            throw new InvalidRunStateException(
                    "Run " + run.getRunId() + " is in status " + run.getStatus() + ", expected " + expected);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize evidence artifact", e);
        }
    }
}
