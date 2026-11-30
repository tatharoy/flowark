package com.flowark.api.web.exception;

import java.util.List;

public class ConflictException extends RuntimeException {

    private final transient List<String> details;

    public ConflictException(String message) {
        this(message, List.of());
    }

    public ConflictException(String message, List<String> details) {
        super(message);
        this.details = List.copyOf(details);
    }

    public List<String> getDetails() {
        return details;
    }
}
