package com.sovereignrescue.clonerecovery.web;

import com.sovereignrescue.clonerecovery.exception.ApprovalRequiredException;
import com.sovereignrescue.clonerecovery.exception.InvalidRunStateException;
import com.sovereignrescue.clonerecovery.exception.NoSuchRunException;
import com.sovereignrescue.clonerecovery.exception.SafetyCheckFailedException;
import com.sovereignrescue.clonerecovery.exception.SimilarityBlockedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NoSuchRunException.class)
    public ResponseEntity<Object> handleNotFound(NoSuchRunException e) {
        return body(HttpStatus.NOT_FOUND, e);
    }

    @ExceptionHandler(SimilarityBlockedException.class)
    public ResponseEntity<Object> handleSimilarityBlocked(SimilarityBlockedException e) {
        return body(HttpStatus.UNPROCESSABLE_ENTITY, e);
    }

    @ExceptionHandler(SafetyCheckFailedException.class)
    public ResponseEntity<Object> handleSafetyFailed(SafetyCheckFailedException e) {
        return body(HttpStatus.UNPROCESSABLE_ENTITY, e);
    }

    @ExceptionHandler(ApprovalRequiredException.class)
    public ResponseEntity<Object> handleApprovalRequired(ApprovalRequiredException e) {
        return body(HttpStatus.PRECONDITION_REQUIRED, e);
    }

    @ExceptionHandler(InvalidRunStateException.class)
    public ResponseEntity<Object> handleInvalidState(InvalidRunStateException e) {
        return body(HttpStatus.CONFLICT, e);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> handleIllegalArgument(IllegalArgumentException e) {
        return body(HttpStatus.BAD_REQUEST, e);
    }

    private ResponseEntity<Object> body(HttpStatus status, Exception e) {
        return ResponseEntity.status(status).body(Map.of(
                "timestamp", Instant.now().toString(),
                "status", status.value(),
                "error", status.getReasonPhrase(),
                "message", String.valueOf(e.getMessage())));
    }
}
