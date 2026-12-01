package com.flowark.api;

import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.config.AskExecutor;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.RunRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** A scripted agent service and an inline executor, so a question streams in the test's own thread and transaction. */
@TestConfiguration
public class FakeAgentConfig {

    /** Plays the events it was given, then fails with {@code failure} when set. */
    public static class FakeAgent implements AgentClient {
        public final List<String> events = new ArrayList<>();
        public AgentUnavailableException failure;
        public RunRequest lastRun;
        public ClarificationAnswer lastAnswer;
        public String cancelled;

        public void reset() {
            events.clear();
            failure = null;
            lastRun = null;
            lastAnswer = null;
            cancelled = null;
        }

        @Override
        public void run(RunRequest request, Consumer<String> sink) throws AgentUnavailableException {
            lastRun = request;
            events.forEach(sink);
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void answer(String runId, ClarificationAnswer answer) {
            lastAnswer = answer;
        }

        @Override
        public void cancel(String runId) {
            cancelled = runId;
        }
    }

    @Bean
    @Primary
    public FakeAgent fakeAgent() {
        return new FakeAgent();
    }

    @Bean
    @Primary
    public AskExecutor inlineAskExecutor() {
        return Runnable::run;
    }
}
