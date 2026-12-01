package com.mnjlabs.auditsim.exception;

import java.util.List;

/** A check definition that cannot be compiled (unknown parameter, operator not valid for the fact type, …). */
public class InvalidCheckException extends RuntimeException {

    private final List<String> errors;

    public InvalidCheckException(List<String> errors) {
        super("Invalid check definition: " + String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
