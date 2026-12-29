package com.sovereignrescue.clonerecovery.exception;

public class NoSuchRunException extends RuntimeException {
    public NoSuchRunException(String runId) {
        super("No such workflow run: " + runId);
    }
}
