package com.flowark.api.web.exception;

import com.flowark.model.common.FieldErrorDetail;
import java.util.List;

public class BadRequestException extends RuntimeException {

    private final transient List<FieldErrorDetail> details;

    public BadRequestException(String message) {
        this(message, List.of());
    }

    public BadRequestException(String message, List<FieldErrorDetail> details) {
        super(message);
        this.details = List.copyOf(details);
    }

    public List<FieldErrorDetail> getDetails() {
        return details;
    }
}
