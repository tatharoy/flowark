package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.agent.StubAgentServer;
import com.flowark.api.config.AskExecutor;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import com.flowark.model.settings.ConnectorRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Ask with the real HTTP client against a stand-in agent service on a real socket: the relay of streamed events cut in the
 * middle, the validation of each event, the spend total and the links fallback, all over HTTP.
 */
@Import(AskOverHttpIT.InlineExecutor.class)
class AskOverHttpIT extends AbstractApiIT {

    @TestConfiguration
    static class InlineExecutor {
        @Bean
        @Primary
        AskExecutor inlineAskExecutor() {
            return Runnable::run;
        }
    }

    private static final StubAgentServer STUB = StubAgentServer.start();
    private static final Instant FROM = Instant.parse("2026-10-28T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-28T11:00:00Z");

    @DynamicPropertySource
    static void agentAddress(DynamicPropertyRegistry registry) {
        registry.add("flowark.agent.url", STUB::url);
        registry.add("flowark.agent.callback-base-url", () -> "http://flowark-api:8080");
    }

    @AfterAll
    static void stop() {
        STUB.close();
    }

    private long organizationId;
    private long productId;
    private long prod;
    private long workflowId;
    /** The agent trails (`trace` events) of the last ask; the event lists of the tests leave them out. */
    private final List<JsonNode> trails = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        STUB.reset();
        productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        long dynatrace = tool(productId, "Dynatrace Logs", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        long aks = platform(productId, "AKS", prod);
        long api = system(productId, "Payment API", "application", dynatrace, aks);
        long db = system(productId, "Payments DB", "database", dynatrace, aks);
        workflowId = workflowId(productId, workflow("Create Payment", api, List.of(api, db), List.of(connection(api, db, true))));
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, null,
                InvestigationMode.AI_ASSISTED, null, null, null)).andExpect(status().isOk());
        putJson("/api/v1/organizations/" + organizationId + "/ai-model", new AiModelSettings(
                List.of(new EnvironmentSwitch(prod, null, true)), new InvestigationLimits(45, 25), new BigDecimal("5.00"), null,
                null)).andExpect(status().isOk());
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + dynatrace, new ConnectorRequest(Transport.CLI,
                List.of(Operation.SEARCH_LOGS), 2, null, "0.40.0", null, "env:FLOWARK_DT_READ_TOKEN")).andExpect(status().isOk());
    }

    private ObjectNode event(int seq, String type, ObjectNode data) {
        ObjectNode event = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("seq", seq)
                .put("type", type);
        event.set("data", data);
        return event;
    }

    private ObjectNode finding(String status) {
        return mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("systemId", 1)
                .put("systemName", "Payment API").put("status", status).put("confidence", "confirmed")
                .put("summary", "Payment API " + status);
    }

    private ObjectNode usage(double cost) {
        ObjectNode usage = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("reads", 2);
        usage.putObject("total").put("input", 100).put("output", 10);
        usage.putArray("agents");
        usage.putObject("cost").put("amount", cost).put("currency", "USD").put("source", "price_list");
        return usage;
    }

    private void stream(String... events) {
        STUB.runEvents = List.of(events);
    }

    private List<JsonNode> ask() throws Exception {
        AskRequest question = new AskRequest("what happened to ord-1?", prod, FROM, TO, "ord-1", workflowId, null);
        MvcResult started = send(post("/api/v1/products/" + productId + "/ask"), question).andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(5000);
        List<JsonNode> events = new ArrayList<>();
        for (String line : started.getResponse().getContentAsString().split("\n")) {
            if (line.startsWith("data:")) {
                JsonNode event = mapper.readTree(line.substring(5));
                if (!"trace".equals(event.path("type").asText())) {
                    events.add(event);
                } else {
                    trails.add(event);
                }
            }
        }
        return events;
    }

    @Test
    void shouldRelayTheStreamedEventsInOrderAndAddTheCostToTheMonth() throws Exception {
        stream(mapper.writeValueAsString(event(0, "progress", mapper.createObjectNode().put("state", "started")
                        .put("message", "Reading"))), mapper.writeValueAsString(event(1, "system_result", finding("failed"))),
                mapper.writeValueAsString(event(2, "usage", usage(0.40))));
        List<JsonNode> events = ask();
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("progress", "system_result", "usage");
        assertThat(events.get(1).get("data").get("status").asText()).isEqualTo("failed");
        JsonNode settings = json(mvc.perform(get("/api/v1/organizations/" + organizationId + "/ai-model")));
        assertThat(settings.get("spentThisMonth").decimalValue()).isEqualByComparingTo("0.40");
    }

    @Test
    void shouldSendTheAgentServiceTheRunWithTheTokenTheLimitsAndTheConnectorReference() throws Exception {
        stream(mapper.writeValueAsString(event(0, "system_result", finding("ok"))));
        ask();
        JsonNode run = mapper.readTree(STUB.lastRunBody);
        assertThat(STUB.lastRunRequestId).startsWith("run-").isEqualTo(run.get("runId").asText());
        assertThat(run.get("question").asText()).isEqualTo("what happened to ord-1?");
        assertThat(run.get("runToken").asText()).contains(".");
        assertThat(run.get("callbackBaseUrl").asText()).isEqualTo("http://flowark-api:8080");
        assertThat(run.get("limits").get("timeSeconds").asInt()).isEqualTo(45);
        assertThat(run.get("limits").get("reads").asInt()).isEqualTo(25);
        JsonNode connector = run.get("connectors").get(0);
        assertThat(connector.get("tool").asText()).isEqualTo("Dynatrace Logs");
        assertThat(connector.get("vendor").asText()).isEqualTo("dynatrace");
        assertThat(connector.get("secretRef").asText()).isEqualTo("env:FLOWARK_DT_READ_TOKEN");
        assertThat(STUB.lastRunBody).doesNotContain("dt0s16");
    }

    @Test
    void shouldDropAnEventThatBreaksTheContractAndKeepTheRest() throws Exception {
        stream(mapper.writeValueAsString(event(0, "system_result", finding("green"))), "this is not json",
                mapper.writeValueAsString(event(1, "system_result", finding("ok"))));
        List<JsonNode> events = ask();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("data").get("status").asText()).isEqualTo("ok");
    }

    @Test
    void shouldFallBackToTheLinksWhenTheAgentServiceAnswersAnError() throws Exception {
        STUB.runStatus(500);
        List<JsonNode> events = ask();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("type").asText()).isEqualTo("fallback");
        assertThat(events.get(0).get("data").get("reason").asText()).isEqualTo("agent_unavailable");
        assertThat(events.get(0).get("data").get("message").asText()).isEqualTo("AI query failed, check directly");
        assertThat(events.get(0).get("data").get("result").get("mode").asText()).isEqualTo("A");
    }

    @Test
    void shouldFallBackToTheLinksOnceTheMonthlyCapIsReachedAndNotCallTheAgentService() throws Exception {
        stream(mapper.writeValueAsString(event(0, "usage", usage(6.00))));
        ask();
        STUB.requests.clear();
        List<JsonNode> second = ask();
        assertThat(second.get(0).get("data").get("reason").asText()).isEqualTo("spend_cap_reached");
        assertThat(STUB.requests).isEmpty();
    }
}
