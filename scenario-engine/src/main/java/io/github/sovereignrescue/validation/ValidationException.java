package io.github.sovereignrescue.validation;

import io.github.sovereignrescue.model.Domain.ValidationError;

import java.util.List;
import java.util.stream.Collectors;

public final class ValidationException extends Exception {
    private final List<ValidationError> errors;

    public ValidationException(List<ValidationError> errors) {
        super(errors.stream()
                .map(error -> error.path() + " [" + error.code() + "]: " + error.message())
                .collect(Collectors.joining(System.lineSeparator())));
        this.errors = List.copyOf(errors);
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
