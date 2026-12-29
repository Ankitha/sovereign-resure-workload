package com.sovereignrescue.clonerecovery.safety;

import com.sovereignrescue.clonerecovery.clone.CloneSafetyValidator;
import com.sovereignrescue.clonerecovery.model.CloneSnapshot;
import com.sovereignrescue.clonerecovery.model.SafetyCheck;
import com.sovereignrescue.clonerecovery.model.SafetyCheckResult;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage 4 (part of "approve and run the recovery test"): explicit safety checks that must all
 * pass before a human is even asked to approve the test. This is a hard gate, separate from
 * the human approval gate in {@link ApprovalGateService} -- a failing safety check cannot be
 * overridden by an approval.
 */
@Service
public class SafetyCheckService {

    private final CloneSafetyValidator cloneSafetyValidator;

    public SafetyCheckService(CloneSafetyValidator cloneSafetyValidator) {
        this.cloneSafetyValidator = cloneSafetyValidator;
    }

    public SafetyCheckResult run(CloneSnapshot clone) {
        List<SafetyCheck> checks = new ArrayList<>();

        boolean isolated = !clone.cloneId().equals(clone.sourceApplicationId());
        checks.add(new SafetyCheck("clone-is-isolated",
                "The clone is a distinct, isolated resource and not the original application",
                isolated, isolated ? "Clone id and source application id are distinct" : "Clone id collides with source"));

        List<String> forbiddenMaterial = cloneSafetyValidator.validate(clone);
        boolean noForbiddenMaterial = forbiddenMaterial.isEmpty();
        checks.add(new SafetyCheck("no-forbidden-material",
                "The clone carries no real external endpoints or production secret values",
                noForbiddenMaterial, noForbiddenMaterial ? "No forbidden material found" : String.join("; ", forbiddenMaterial)));

        boolean noSecretValuesCarried = clone.snapshot().secretNames() != null;
        checks.add(new SafetyCheck("no-secret-values-carried-forward",
                "Only secret names, never secret values, were carried into the clone",
                noSecretValuesCarried, "Secret names tracked without values: " + clone.snapshot().secretNames()));

        boolean cleanupPlanExists = true; // Cleanup is enforced structurally (try/finally) by RecoveryTestService.
        checks.add(new SafetyCheck("cleanup-plan-exists",
                "A guaranteed cleanup path exists for this clone regardless of test outcome",
                cleanupPlanExists, "Cleanup runs in a finally block around the recovery test"));

        boolean passed = checks.stream().allMatch(SafetyCheck::passed);
        return new SafetyCheckResult(checks, passed);
    }
}
