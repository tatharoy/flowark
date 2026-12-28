package com.flowark.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.flowark.api.config.AgentProperties;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.Limits;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.ConnectorTestRequest;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
import com.flowark.model.agent.AgentMessages.RunRequest;
import com.flowark.model.agent.QueryMessages.QueryConvertRequest;
import com.flowark.model.agent.QueryMessages.QueryTestRequest;
import com.flowark.model.prompt.PromptConversion;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The real HTTP client against a stand-in agent service on a real socket: the stream, the failures, the calls around it. */
class HttpAgentClientServerTest {

    private static StubAgentServer stub;
    private final ObjectMapper mapper = JsonMapper.builder().findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    @BeforeAll
    static void start() {
        stub = StubAgentServer.start();
    }

    @AfterAll
    static void stop() {
        stub.close();
    }

    @BeforeEach
    void reset() {
        stub.reset();
    }

    private HttpAgentClient client(String url) {
        return new HttpAgentClient(new AgentProperties(url, null, null, Duration.ofSeconds(2), null), mapper);
    }

    private RunRequest run() {
        return new RunRequest("flowark/v1", "run-1", 1, 3, "production", "what happened?",
                new Window(Instant.parse("2026-11-05T09:00:00Z"), Instant.parse("2026-11-05T10:00:00Z")), "token", "http://api",
                new Limits(60, 40, null, null, null, null), List.of(), null, null);
    }

    private static String event(int seq, String type, String data) {
        return "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"seq\":" + seq + ",\"type\":\"" + type
                + "\",\"data\":" + data + "}";
    }

    @Test
    void shouldHandOverEveryEventInOrderEvenWhenCutInTheMiddle() throws Exception {
        stub.runEvents = List.of(event(0, "progress", "{\"state\":\"started\",\"message\":\"Reading\"}"),
                event(1, "system_result", "{\"systemId\":1,\"status\":\"ok\"}"), event(2, "answer", "{\"headline\":\"H\"}"));
        List<String> received = new ArrayList<>();
        client(stub.url()).run(run(), received::add);
        assertThat(received).containsExactlyElementsOf(stub.runEvents);
        assertThat(stub.requests).containsExactly("POST /v1/runs");
        assertThat(stub.lastRunRequestId).isEqualTo("run-1");
        assertThat(mapper.readTree(stub.lastRunBody).get("question").asText()).isEqualTo("what happened?");
        assertThat(mapper.readTree(stub.lastRunBody).get("runToken").asText()).isEqualTo("token");
    }

    @Test
    void shouldFinishWithoutEventsWhenTheStreamIsEmpty() throws Exception {
        List<String> received = new ArrayList<>();
        client(stub.url()).run(run(), received::add);
        assertThat(received).isEmpty();
    }

    @Test
    void shouldFailWhenTheAgentServiceAnswersAnError() {
        stub.runStatus(500);
        assertThatThrownBy(() -> client(stub.url()).run(run(), e -> { }))
                .isInstanceOf(AgentUnavailableException.class).hasMessageContaining("500");
    }

    @Test
    void shouldFailWhenNothingListensAtTheAddress() {
        StubAgentServer gone = StubAgentServer.start();
        String address = gone.url();
        gone.close();
        HttpAgentClient closed = client(address);
        assertThatThrownBy(() -> closed.run(run(), e -> { })).isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("could not be reached");
        assertThatThrownBy(() -> closed.cancel("run-1")).isInstanceOf(AgentUnavailableException.class);
        assertThatThrownBy(() -> closed.answer("run-1", new ClarificationAnswer("flowark/v1", "run-1", "a")))
                .isInstanceOf(AgentUnavailableException.class);
        assertThatThrownBy(() -> closed.testConnector(testRequest())).isInstanceOf(AgentUnavailableException.class);
    }

    @Test
    void shouldCancelARunWithADeleteAndFailWhenTheRunIsUnknown() throws Exception {
        client(stub.url()).cancel("run-1");
        assertThat(stub.requests).containsExactly("DELETE /v1/runs/run-1");
        stub.otherStatus(404);
        assertThatThrownBy(() -> client(stub.url()).cancel("run-2")).isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("404");
    }

    @Test
    void shouldSendTheClarificationAnswerToTheRun() throws Exception {
        client(stub.url()).answer("run-1", new ClarificationAnswer("flowark/v1", "run-1", "staging"));
        assertThat(stub.requests).containsExactly("POST /v1/runs/run-1/clarification");
        assertThat(mapper.readTree(stub.lastClarificationBody).get("optionId").asText()).isEqualTo("staging");
    }

    @Test
    void shouldSendTheTypedTextOfAClarificationAnswerToTheRun() throws Exception {
        client(stub.url()).answer("run-1", new ClarificationAnswer("flowark/v1", "run-1", "other", "the nightly batch"));
        assertThat(mapper.readTree(stub.lastClarificationBody).get("text").asText()).isEqualTo("the nightly batch");
        assertThat(mapper.readTree(stub.lastClarificationBody).get("optionId").asText()).isEqualTo("other");
    }

    private ConnectorTestRequest testRequest() {
        return new ConnectorTestRequest("flowark/v1", "test-1", new Connector("Dynatrace Logs", Transport.CLI,
                List.of(Operation.SEARCH_LOGS), null, null, "0.40.0", null, "env:FLOWARK_DT_READ_TOKEN", "dynatrace"), null);
    }

    @Test
    void shouldReadTheResultOfATestRead() throws Exception {
        stub.testBody = "{\"version\":\"flowark/v1\",\"runId\":\"test-1\",\"ok\":true,"
                + "\"message\":\"Dynatrace: read worked (1 row)\","
                + "\"durationMs\":420,\"rows\":1}";
        ConnectorTestResult result = client(stub.url()).testConnector(testRequest());
        assertThat(result.ok()).isTrue();
        assertThat(result.message()).isEqualTo("Dynatrace: read worked (1 row)");
        assertThat(result.durationMs()).isEqualTo(420);
        assertThat(result.rows()).isEqualTo(1);
        assertThat(stub.requests).containsExactly("POST /v1/connectors/test");
        assertThat(mapper.readTree(stub.lastTestBody).get("connector").get("secretRef").asText())
                .isEqualTo("env:FLOWARK_DT_READ_TOKEN");
    }

    @Test
    void shouldFailATestReadOnAnErrorOrAnAnswerThatIsNotValid() {
        stub.testStatus(502);
        assertThatThrownBy(() -> client(stub.url()).testConnector(testRequest())).isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("502");
        stub.testStatus(200);
        stub.testBody = "not json";
        assertThatThrownBy(() -> client(stub.url()).testConnector(testRequest())).isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("not valid");
    }

    private static QueryTestRequest queryTest() {
        return new QueryTestRequest("flowark/v1", "Dynatrace Logs", "fetch logs", null, null);
    }

    @Test
    void shouldAskTheAgentServiceToConvertAQueryAndReadItsAnswer() throws Exception {
        stub.testBody = "{\"name\":\"Errors\",\"text\":\"Errors?\",\"source\":\"fetch logs\",\"query\":\"fetch logs\","
                + "\"steps\":[\"Reads logs\"],\"notes\":[],\"values\":[]}";
        PromptConversion result = client(stub.url()).convertQuery(new QueryConvertRequest("flowark/v1",
                "Dynatrace Logs", "fetch logs", null, null, List.of(), null, false));
        assertThat(result.steps()).containsExactly("Reads logs");
        assertThat(stub.requests).containsExactly("POST /v1/queries/convert");
        assertThat(mapper.readTree(stub.lastQueryBody).get("query").asText()).isEqualTo("fetch logs");
    }

    @Test
    void shouldCountTheRowsOfAQueryTest() throws Exception {
        stub.testBody = "{\"rows\":3,\"durationMs\":800}";
        assertThat(client(stub.url()).testQuery(queryTest()).rows()).isEqualTo(3);
        assertThat(stub.requests).containsExactly("POST /v1/queries/test");
    }

    @Test
    void shouldTurnAnErrorSentenceIntoARefusal() {
        stub.testBody = "{\"error\":\"Dynatrace: the field does not exist.\"}";
        assertThatThrownBy(() -> client(stub.url()).testQuery(queryTest()))
                .isInstanceOf(QueryRefusedException.class).hasMessage("Dynatrace: the field does not exist.");
    }

    @Test
    void shouldFailAQueryWhenTheAgentServiceFailsOrSendsNonsense() {
        stub.testStatus(500);
        assertThatThrownBy(() -> client(stub.url()).testQuery(queryTest())).isInstanceOf(AgentUnavailableException.class);
        stub.testStatus(200);
        stub.testBody = "not json";
        assertThatThrownBy(() -> client(stub.url()).testQuery(queryTest())).isInstanceOf(AgentUnavailableException.class);
    }
}
