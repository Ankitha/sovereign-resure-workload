package com.sovereignrescue.clonerecovery.exception;

/** Thrown when the recovery test is blocked because the clone is not similar enough to the original. */
public class SimilarityBlockedException extends RuntimeException {
    public SimilarityBlockedException(String message) {
        super(message);
    }
}
