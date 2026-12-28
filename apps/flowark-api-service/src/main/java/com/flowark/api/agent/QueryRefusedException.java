package com.flowark.api.agent;

/** The query could not be converted or run; the message is the tool's own sentence, for the person who wrote it. */
public class QueryRefusedException extends Exception {

    private static final long serialVersionUID = 1L;

    public QueryRefusedException(String message) {
        super(message);
    }
}
