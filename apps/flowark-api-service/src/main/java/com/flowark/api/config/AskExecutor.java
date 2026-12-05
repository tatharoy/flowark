package com.flowark.api.config;

/** Runs a question off the request thread. A port so tests can run it inline in the test's own transaction. */
@FunctionalInterface
public interface AskExecutor {

    void run(Runnable task);
}
