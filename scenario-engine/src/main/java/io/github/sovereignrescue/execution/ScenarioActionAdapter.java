package io.github.sovereignrescue.execution;

import io.github.sovereignrescue.model.Domain.ScenarioAction;
import io.github.sovereignrescue.model.Domain.OperationalStatus;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

public interface ScenarioActionAdapter {
    String name();
    boolean liveCapable();
    boolean supports(ScenarioAction action);
    AdapterResult preflight(ScenarioAction action, ExecutionContext context);
    AdapterResult execute(ScenarioAction action, ExecutionContext context);
    AdapterResult verify(ScenarioAction action, ExecutionContext context);
    AdapterResult rollback(ScenarioAction action, ExecutionContext context);
    default AdapterResult verifyRecovery(ScenarioAction action, ExecutionContext context) {
        return AdapterResult.success("verify-recovery", null, "Recovery verification is not required");
    }

    record ExecutionContext(
            String runId, String environment, boolean dryRun, String approvalToken,
            Set<String> allowlistedEnvironments, Duration timeout, Map<String, String> metadata) {
        public ExecutionContext {
            allowlistedEnvironments = allowlistedEnvironments == null
                    ? Set.of() : Set.copyOf(allowlistedEnvironments);
            timeout = timeout == null ? Duration.ofMinutes(5) : timeout;
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }

    record AdapterResult(
            OperationalStatus status, String operation, String resource,
            String message, Map<String, String> details) {
        public AdapterResult {
            status = status == null ? OperationalStatus.FAILED : status;
            operation = operation == null ? "adapter-operation" : operation;
            message = OperationalRedactor.redact(message);
            details = OperationalRedactor.redact(details);
        }

        public boolean success() { return status == OperationalStatus.SUCCESS; }
        public static AdapterResult success(String message) {
            return success("adapter-operation", null, message);
        }
        public static AdapterResult success(String operation, String resource, String message) {
            return new AdapterResult(OperationalStatus.SUCCESS, operation, resource, message, Map.of());
        }
        public static AdapterResult failure(String message) {
            return failure("adapter-operation", null, message);
        }
        public static AdapterResult failure(String operation, String resource, String message) {
            return new AdapterResult(OperationalStatus.FAILED, operation, resource, message, Map.of());
        }
        public static AdapterResult unsupported(String operation, String resource, String message) {
            return new AdapterResult(OperationalStatus.UNSUPPORTED, operation, resource, message, Map.of());
        }
    }
}
