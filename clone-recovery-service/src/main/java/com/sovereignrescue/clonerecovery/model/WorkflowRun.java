package com.sovereignrescue.clonerecovery.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The mutable aggregate tracking one end-to-end workflow run across its eight stages. Held
 * in-memory by {@code RunRepository}, keyed by {@link #runId}. Every stage transition appends
 * to {@link #auditLog} so the sequence of what happened (and who approved what) is visible
 * even before the final evidence package is sealed.
 */
@Getter
@Setter
public class WorkflowRun {
    private final String runId;
    private final Instant createdAt = Instant.now();
    private RunStatus status = RunStatus.CREATED;

    private ApplicationSnapshot originalSnapshot;
    private CloneSnapshot cloneSnapshot;
    private SimilarityReport similarityReport;
    private RecoveryTestResult baselineTestResult;
    private EvaluationResult baselineEvaluation;
    private SafetyCheckResult safetyCheckResult;
    private Approval testApproval;
    private RecoveryTestResult firstTestResult;
    private EvaluationResult firstEvaluation;
    private FixSuggestion fixSuggestion;
    private Approval fixApproval;
    private RecoveryTestResult retestResult;
    private EvaluationResult finalEvaluation;
    private FinalReport finalReport;
    private String failureReason;

    private final List<String> auditLog = new ArrayList<>();

    public WorkflowRun(String runId) {
        this.runId = runId;
        log("Run created");
    }

    public void log(String message) {
        auditLog.add(Instant.now() + " " + message);
    }
}
