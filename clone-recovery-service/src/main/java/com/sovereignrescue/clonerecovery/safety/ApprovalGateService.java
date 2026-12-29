package com.sovereignrescue.clonerecovery.safety;

import com.sovereignrescue.clonerecovery.exception.ApprovalRequiredException;
import com.sovereignrescue.clonerecovery.model.Approval;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * The mandatory human-approval gate. Nothing that disrupts the clone, or applies an
 * AI-suggested fix and retests, may proceed without a recorded {@link Approval}.
 */
@Service
public class ApprovalGateService {

    public Approval approve(String approver, String note) {
        if (approver == null || approver.isBlank()) {
            throw new ApprovalRequiredException("An approver identity is required to approve this stage");
        }
        return new Approval(approver, Instant.now(), note);
    }

    public void requireApproval(Approval approval, String stageName) {
        if (approval == null) {
            throw new ApprovalRequiredException("Stage '" + stageName + "' requires human approval before it can proceed");
        }
    }
}
