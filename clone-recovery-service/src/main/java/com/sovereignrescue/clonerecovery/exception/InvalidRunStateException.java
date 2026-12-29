package com.sovereignrescue.clonerecovery.exception;

/** Thrown when a stage is invoked while the run is not in the status that stage requires. */
public class InvalidRunStateException extends RuntimeException {
    public InvalidRunStateException(String message) {
        super(message);
    }
}
