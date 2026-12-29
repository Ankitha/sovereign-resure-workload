package com.sovereignrescue.clonerecovery.model;

import java.time.Instant;

/** A recorded human approval for a gated stage (running the test, or applying a fix and retesting). */
public record Approval(String approver, Instant approvedAt, String note) {
}
