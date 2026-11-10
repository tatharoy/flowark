package com.flowark.linking;

/** A dialect file is invalid; the message names the file and the problem. */
public class DialectException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DialectException(String message, Throwable cause) {
        super(message, cause);
    }

    public DialectException(String message) {
        super(message);
    }
}
