package com.sovereignrescue.clonerecovery.exception;

/** Thrown when a safety check fails (e.g. clone would touch production, or no cleanup plan exists). */
public class SafetyCheckFailedException extends RuntimeException {
    public SafetyCheckFailedException(String message) {
        super(message);
    }
}
