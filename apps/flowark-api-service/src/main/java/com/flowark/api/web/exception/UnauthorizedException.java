package com.flowark.api.web.exception;

/** A caller of the internal agent tools has no valid run token (401). */
public class UnauthorizedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnauthorizedException(String message) {
        super(message);
    }
}
