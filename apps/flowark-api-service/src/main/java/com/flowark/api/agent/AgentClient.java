package com.flowark.api.agent;

import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.ConnectorTestRequest;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
import com.flowark.model.agent.AgentMessages.RunRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn;
import com.flowark.model.agent.QueryMessages.QueryConvertRequest;
import com.flowark.model.agent.QueryMessages.QueryTestRequest;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptTestResult;
import java.util.function.Consumer;

/** The API's side of the conversation with the agent service (a separate pod). Port, so tests can replace it. */
public interface AgentClient {

    /**
     * Starts a run and hands over the JSON of each server-sent event as it arrives, until the stream ends.
     *
     * @throws AgentUnavailableException when the agent service cannot be reached or answers with a failure
     */
    void run(RunRequest request, Consumer<String> events) throws AgentUnavailableException;

    /** Gives the agent service the user's answer to its one clarifying question. */
    void answer(String runId, ClarificationAnswer answer) throws AgentUnavailableException;

    /** Stops a run; the agent service stops reading tools. */
    void cancel(String runId) throws AgentUnavailableException;

    /** Tries one read through a connector (Settings → Connectors, Test read). The answer is shown once, never stored. */
    ConnectorTestResult testConnector(ConnectorTestRequest request) throws AgentUnavailableException;

    /** One turn of the attributes assistant: one model call, no tool read. A missing model is an answer with an error. */
    AttributesAssistTurn assistAttributes(AttributesAssistRequest request) throws AgentUnavailableException;

    /**
     * Runs a pasted query once and has the model describe it.
     *
     * @throws QueryRefusedException when the tool or the agent service refuses the query
     */
    PromptConversion convertQuery(QueryConvertRequest request) throws AgentUnavailableException, QueryRefusedException;

    /** Runs a filled query once and counts its rows. */
    PromptTestResult testQuery(QueryTestRequest request) throws AgentUnavailableException, QueryRefusedException;
}
