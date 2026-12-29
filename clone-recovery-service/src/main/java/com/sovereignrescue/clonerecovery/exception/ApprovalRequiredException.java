package com.sovereignrescue.clonerecovery.exception;

/** Thrown when a stage requires a human approval that has not yet been recorded for the run. */
public class ApprovalRequiredException extends RuntimeException {
    public ApprovalRequiredException(String message) {
        super(message);
    }
}
