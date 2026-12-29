package io.github.sovereignrescue.execution;

import io.github.sovereignrescue.execution.ScenarioActionAdapter.AdapterResult;
import io.github.sovereignrescue.execution.ScenarioActionAdapter.ExecutionContext;
import io.github.sovereignrescue.model.Domain.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

public final class SafeScenarioExecutor {
    public ExecutionOutcome run(
            ScenarioDefinition scenario, ScenarioActionAdapter adapter, ExecutionContext context) {
        List<AuditEvent> audit = new ArrayList<>();
        List<ScenarioAction> changed = new ArrayList<>();
        boolean live = adapter.liveCapable() && !context.dryRun();

        if (live && scenario.safetyClassification() != SafetyClassification.LIVE_GUARDED) {
            reject(audit, context, scenario.actions().isEmpty() ? null : scenario.actions().getFirst(),
                    adapter, AdapterResult.unsupported("guard", null,
                            "Live execution requires LIVE_GUARDED safety classification"));
            return new ExecutionOutcome(false, false, false, audit);
        }

        for (ScenarioAction action : scenario.actions()) {
            if (!adapter.supports(action)) {
                reject(audit, context, action, adapter, AdapterResult.unsupported(
                        "map-action", null, "Adapter does not support this action type"));
                return failure(changed, adapter, context, audit);
            }
            if (live) {
                if (context.approvalToken() == null || context.approvalToken().isBlank()) {
                    reject(audit, context, action, adapter,
                            AdapterResult.failure("guard", null, "Explicit live approval is required"));
                    return failure(changed, adapter, context, audit);
                }
                if (!context.allowlistedEnvironments().contains(context.environment())) {
                    reject(audit, context, action, adapter,
                            AdapterResult.failure("guard", null, "Recovery target is not allowlisted"));
                    return failure(changed, adapter, context, audit);
                }
            }

            audit.add(event(context, action, adapter, AuditEventType.PREFLIGHT_STARTED,
                    AdapterResult.success("preflight", null, "Preflight started")));
            AdapterResult preflight = timed(() -> adapter.preflight(action, context), context);
            if (!preflight.success()) {
                reject(audit, context, action, adapter, preflight);
                return failure(changed, adapter, context, audit);
            }
            audit.add(event(context, action, adapter, AuditEventType.PREFLIGHT_PASSED, preflight));
            audit.add(event(context, action, adapter, AuditEventType.ACTION_PLANNED,
                    AdapterResult.success("plan", preflight.resource(),
                            context.dryRun() ? "Dry-run action planned" : "Action approved for execution")));
            if (context.dryRun() && adapter.liveCapable()) continue;

            AdapterResult execution = timed(() -> adapter.execute(action, context), context);
            changed.add(action);
            if (!execution.success()) {
                reject(audit, context, action, adapter, execution);
                return failure(changed, adapter, context, audit);
            }
            audit.add(event(context, action, adapter, AuditEventType.ACTION_EXECUTED, execution));
            AdapterResult verification = timed(() -> adapter.verify(action, context), context);
            if (!verification.success()) {
                reject(audit, context, action, adapter, verification);
                return failure(changed, adapter, context, audit);
            }
            audit.add(event(context, action, adapter, AuditEventType.VERIFIED, verification));
        }

        if (live) {
            RollbackOutcome rollback = rollback(changed, adapter, context, audit);
            restoreInterrupt(rollback.interrupted());
            return new ExecutionOutcome(rollback.success(), rollback.performed(),
                    rollback.recoveryVerified(), audit);
        }
        return new ExecutionOutcome(true, false, false, audit);
    }

    private static ExecutionOutcome failure(
            List<ScenarioAction> changed, ScenarioActionAdapter adapter,
            ExecutionContext context, List<AuditEvent> audit) {
        RollbackOutcome rollback = rollback(changed, adapter, context, audit);
        restoreInterrupt(rollback.interrupted());
        return new ExecutionOutcome(false, rollback.performed(), rollback.recoveryVerified(), audit);
    }

    private static AdapterResult timed(
            Callable<AdapterResult> operation, ExecutionContext context) {
        ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
        Future<AdapterResult> future = executor.submit(operation);
        try {
            AdapterResult result = future.get(context.timeout().toMillis(), TimeUnit.MILLISECONDS);
            return result == null ? AdapterResult.failure("adapter-operation", null,
                    "Adapter returned no operational result") : result;
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.interrupted();
            return new AdapterResult(OperationalStatus.FAILED, "adapter-operation", null,
                    "Adapter operation interrupted", Map.of("interrupted", "true"));
        } catch (TimeoutException exception) {
            future.cancel(true);
            return AdapterResult.failure("adapter-operation", null, "Adapter operation timed out");
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            return AdapterResult.failure("adapter-operation", null,
                    "Adapter operation failed: " + (cause == null ? "unknown error" : cause.getMessage()));
        } finally {
            executor.shutdownNow();
        }
    }

    private static RollbackOutcome rollback(
            List<ScenarioAction> changed, ScenarioActionAdapter adapter,
            ExecutionContext context, List<AuditEvent> audit) {
        boolean performed = false;
        boolean success = true;
        boolean recovered = true;
        boolean interrupted = audit.stream().anyMatch(event ->
                "true".equals(event.details().get("interrupted")));
        for (int i = changed.size() - 1; i >= 0; i--) {
            performed = true;
            ScenarioAction action = changed.get(i);
            audit.add(event(context, action, adapter, AuditEventType.ROLLBACK_STARTED,
                    AdapterResult.success("rollback", null, "Rollback started")));
            AdapterResult result = timed(() -> adapter.rollback(action, context), context);
            success &= result.success();
            audit.add(event(context, action, adapter, AuditEventType.ROLLBACK_COMPLETED, result));
            AdapterResult verification = timed(() -> adapter.verifyRecovery(action, context), context);
            recovered &= verification.success();
            audit.add(event(context, action, adapter,
                    verification.success() ? AuditEventType.RECOVERY_VERIFIED : AuditEventType.REJECTED,
                    verification));
            interrupted |= "true".equals(result.details().get("interrupted"))
                    || "true".equals(verification.details().get("interrupted"));
        }
        return new RollbackOutcome(performed, success && recovered, recovered, interrupted);
    }

    private static void restoreInterrupt(boolean interrupted) {
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void reject(
            List<AuditEvent> audit, ExecutionContext context, ScenarioAction action,
            ScenarioActionAdapter adapter, AdapterResult result) {
        audit.add(event(context, action, adapter, AuditEventType.REJECTED, result));
    }

    private static AuditEvent event(
            ExecutionContext context, ScenarioAction action, ScenarioActionAdapter adapter,
            AuditEventType type, AdapterResult result) {
        return new AuditEvent(Instant.now(), context.runId(), type,
                action == null ? null : action.id(), adapter.name(), result.status(),
                result.resource(), result.message(), result.details());
    }

    private record RollbackOutcome(
            boolean performed, boolean success, boolean recoveryVerified, boolean interrupted) {}

    public record ExecutionOutcome(
            boolean success, boolean rollbackPerformed, boolean recoveryVerified,
            List<AuditEvent> auditEvents) {
        public ExecutionOutcome {
            auditEvents = List.copyOf(auditEvents);
        }
    }
}
