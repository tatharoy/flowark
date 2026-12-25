package com.flowark.api;

import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.config.AskExecutor;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.ConnectorTestRequest;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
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
        public final List<ClarificationAnswer> answers = new ArrayList<>();
        public String cancelled;
        public ConnectorTestResult testResult;
        public ConnectorTestRequest lastTest;
        public com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn assistTurn;
        public final List<com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest> assists = new ArrayList<>();

        public void reset() {
            events.clear();
            failure = null;
            lastRun = null;
            lastAnswer = null;
            answers.clear();
            cancelled = null;
            testResult = null;
            lastTest = null;
            assistTurn = null;
            assists.clear();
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
            answers.add(answer);
        }

        @Override
        public void cancel(String runId) {
            cancelled = runId;
        }

        @Override
        public ConnectorTestResult testConnector(ConnectorTestRequest request) throws AgentUnavailableException {
            lastTest = request;
            if (failure != null) {
                throw failure;
            }
            return testResult;
        }

        @Override
        public com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn assistAttributes(
                com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest request)
                throws AgentUnavailableException {
            assists.add(request);
            if (failure != null) {
                throw failure;
            }
            return assistTurn;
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
