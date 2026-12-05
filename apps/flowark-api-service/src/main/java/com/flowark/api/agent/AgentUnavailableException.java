package com.flowark.api.agent;

/** The agent service is down, did not answer in time or failed. Investigate then falls back to the links. */
public class AgentUnavailableException extends Exception {

    private static final long serialVersionUID = 1L;

    public AgentUnavailableException(String message) {
        super(message);
    }

    public AgentUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
