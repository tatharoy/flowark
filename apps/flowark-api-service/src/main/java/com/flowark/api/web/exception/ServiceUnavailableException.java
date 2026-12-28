package com.flowark.api.web.exception;

/** Something the request needs is not there right now: the agent service, a connection, or permission to read. */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message) {
        super(message);
    }
}
