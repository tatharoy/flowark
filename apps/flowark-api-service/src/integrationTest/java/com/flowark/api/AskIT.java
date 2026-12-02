package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.FakeAgentConfig.FakeAgent;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** Ask: gates, relaying validated events, the links fallback, spend and the run token. The agent service is a fake. */
@Import(FakeAgentConfig.class)
@TestPropertySource(properties = {"flowark.agent.url=http://agent.invalid", "flowark.agent.callback-base-url="
        + "http://flowark-api:8080", "flowark.agent.connectors[0].tool=Splunk", "flowark.agent.connectors[0].transport=cli",
        "flowark.agent.connectors[0].capabilities[0]=search_logs",
        "flowark.agent.connectors[0].secret-ref=vault:secret/flowark/splunk-ro"})
class AskIT extends AbstractApiIT {

    private static final Instant FROM = Instant.parse("2026-10-28T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-28T11:00:00Z");

    @Autowired
    private FakeAgent agent;

    private long organizationId;
    private long productId;
    private long prod;
    private long workflowId;
    private long api;

    @BeforeEach
    void setUp() throws Exception {
        agent.reset();
        productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        long splunk = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com/");
        long aks = platform(productId, "AKS", prod);
        api = system(productId, "Payment API", "application", splunk, aks);
        long db = system(productId, "Payments DB", "database", splunk, aks);
        workflowId = workflowId(productId, workflow("Create Payment", api, List.of(api, db),
                List.of(connection(api, db, true))));
    }

    private void mode(InvestigationMode mode) throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, null, mode, null, null, null))
                .andExpect(status().isOk());
    }

    private void aiOn(BigDecimal cap) throws Exception {
        mode(InvestigationMode.AI_ASSISTED);
        putJson("/api/v1/organizations/" + organizationId + "/ai-model", new AiModelSettings(
                List.of(new EnvironmentSwitch(prod, null, true)), new InvestigationLimits(45, 25), cap, null, null))
                .andExpect(status().isOk());
    }

    private ObjectNode event(int seq, String type, ObjectNode data) {
        ObjectNode event = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("seq", seq)
                .put("type", type);
        event.set("data", data);
        return event;
    }

    private ObjectNode finding(String status) {
        ObjectNode f = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("systemId", api)
                .put("status", status).put("confidence", "confirmed").put("summary", "Payment API " + status);
        return f;
    }

    private void script(ObjectNode... events) throws Exception {
        for (ObjectNode e : events) {
            agent.events.add(mapper.writeValueAsString(e));
        }
    }

    private List<JsonNode> ask(AskRequest request) throws Exception {
        MvcResult started = send(post("/api/v1/products/" + productId + "/ask"), request)
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(5000);
        List<JsonNode> events = new ArrayList<>();
        for (String line : started.getResponse().getContentAsString().split("\n")) {
            if (line.startsWith("data:")) {
                events.add(mapper.readTree(line.substring(5)));
            }
        }
        return events;
    }

    private AskRequest question(String identifier, Long workflow) {
        return new AskRequest("what happened to ord-1?", prod, FROM, TO, identifier, workflow, null);
    }

    @Test
    void shouldFallBackToLinksWhenAiIsSwitchedOffForTheEnvironment() throws Exception {
        mode(InvestigationMode.AI_ASSISTED);
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).hasSize(1);
        JsonNode fallback = events.get(0);
        assertThat(fallback.get("type").asText()).isEqualTo("fallback");
        assertThat(fallback.get("data").get("reason").asText()).isEqualTo("ai_disabled");
        assertThat(fallback.get("data").get("result").get("mode").asText()).isEqualTo("A");
        assertThat(agent.lastRun).isNull();
    }

    @Test
    void shouldAnswerWithTheLinksWhenTheProductIsInLinksOnlyMode() throws Exception {
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("data").get("reason").asText()).isEqualTo("mode_links_only");
        assertThat(events.get(0).get("data").get("message").asText()).contains("Links-Only").contains("AI Assisted");
        assertThat(events.get(0).get("data").get("result").get("mode").asText()).isEqualTo("A");
        assertThat(agent.lastRun).isNull();
    }

    @Test
    void shouldGiveTheAgentTheToolsVendorSoItPicksTheAdapter() throws Exception {
        aiOn(null);
        ask(question("ord-1", workflowId));
        assertThat(agent.lastRun.connectors().get(0).vendor()).isEqualTo("splunk");
    }

    @Test
    void shouldRelayTheEventsOfTheAgentServiceInOrder() throws Exception {
        aiOn(null);
        script(event(0, "progress", mapper.createObjectNode().put("state", "started").put("message", "Reading")),
                event(1, "system_result", finding("failed")));
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("progress", "system_result");
        assertThat(events.get(1).get("data").get("status").asText()).isEqualTo("failed");
        assertThat(agent.lastRun.question()).isEqualTo("what happened to ord-1?");
        assertThat(agent.lastRun.limits().timeSeconds()).isEqualTo(45);
        assertThat(agent.lastRun.limits().reads()).isEqualTo(25);
        assertThat(agent.lastRun.environment()).isEqualTo("production");
        assertThat(agent.lastRun.hints().identifier()).isEqualTo("ord-1");
        assertThat(agent.lastRun.connectors()).hasSize(1);
        assertThat(agent.lastRun.connectors().get(0).secretRef()).isEqualTo("vault:secret/flowark/splunk-ro");
        assertThat(agent.lastRun.callbackBaseUrl()).isEqualTo("http://flowark-api:8080");
    }

    @Test
    void shouldReturnTheRunIdInAHeader() throws Exception {
        aiOn(null);
        MvcResult started = send(post("/api/v1/products/" + productId + "/ask"), question("ord-1", workflowId))
                .andReturn();
        assertThat(started.getResponse().getHeader("X-Flowark-Request")).startsWith("run-");
        assertThat(agent.lastRun.runId()).isEqualTo(started.getResponse().getHeader("X-Flowark-Request"));
    }

    @Test
    void shouldNeverRelayAnEventThatBreaksTheContract() throws Exception {
        aiOn(null);
        ObjectNode bad = finding("green");
        script(event(0, "system_result", bad), event(1, "system_result", finding("ok")));
        agent.events.add("not json at all");
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("data").get("status").asText()).isEqualTo("ok");
    }

    @Test
    void shouldFallBackWithTheLinksWhenTheAgentServiceFailsBeforeAnyResult() throws Exception {
        aiOn(null);
        agent.failure = new AgentUnavailableException("down");
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("data").get("reason").asText()).isEqualTo("agent_unavailable");
        assertThat(events.get(0).get("data").get("message").asText()).isEqualTo("AI query failed, check directly");
        assertThat(events.get(0).get("data").get("result").get("links")).isNotEmpty();
    }

    @Test
    void shouldKeepTheFinishedRowsAndSayWhatStoppedWhenTheAgentFailsLater() throws Exception {
        aiOn(null);
        script(event(0, "system_result", finding("ok")));
        agent.failure = new AgentUnavailableException("connection reset");
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("system_result", "error");
        assertThat(events.get(1).get("seq").asInt()).isEqualTo(1);
    }

    @Test
    void shouldFallBackWithoutLinksWhenTheQuestionNamesNothing() throws Exception {
        List<JsonNode> events = ask(new AskRequest("are my platforms ok?", prod, null, null, null, null, null));
        assertThat(events.get(0).get("data").has("result")).isFalse();
    }

    @Test
    void shouldAddTheCostOfARunToTheMonthlyTotalOnly() throws Exception {
        aiOn(new BigDecimal("1.00"));
        ObjectNode usage = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("reads", 2);
        usage.putObject("total").put("input", 100).put("output", 10);
        usage.putArray("agents");
        usage.putObject("cost").put("amount", 0.40).put("currency", "USD").put("source", "price_list");
        script(event(0, "usage", usage));
        ask(question("ord-1", workflowId));
        JsonNode settings = json(mvc.perform(get("/api/v1/organizations/" + organizationId + "/ai-model")));
        assertThat(settings.get("spentThisMonth").decimalValue()).isEqualByComparingTo("0.40");
        assertThat(settings.get("month").asText()).matches("\\d{4}-\\d{2}");
    }

    @Test
    void shouldFallBackToLinksWhenTheMonthlyCapIsReached() throws Exception {
        aiOn(new BigDecimal("0.30"));
        ObjectNode usage = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("reads", 2);
        usage.putObject("total").put("input", 100).put("output", 10);
        usage.putArray("agents");
        usage.putObject("cost").put("amount", 0.40).put("currency", "USD").put("source", "gateway");
        script(event(0, "usage", usage));
        ask(question("ord-1", workflowId));
        agent.reset();
        List<JsonNode> second = ask(question("ord-1", workflowId));
        assertThat(second.get(0).get("data").get("reason").asText()).isEqualTo("spend_cap_reached");
        assertThat(agent.lastRun).isNull();
    }

    @Test
    void shouldRejectAnUnknownEnvironmentAndABlankQuestion() throws Exception {
        send(post("/api/v1/products/" + productId + "/ask"), new AskRequest("hi", 9999L, null, null, null, null,
                null)).andExpect(status().isNotFound());
        send(post("/api/v1/products/" + productId + "/ask"), new AskRequest(" ", prod, null, null, null, null,
                null)).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRelayTheClarificationAnswerAndTheCancel() throws Exception {
        mvc.perform(post("/api/v1/products/" + productId + "/ask/run-1/clarification")
                .contentType("application/json").content("{\"version\":\"flowark/v1\",\"runId\":\"run-1\","
                        + "\"optionId\":\"prod\"}")).andExpect(status().isAccepted());
        assertThat(agent.lastAnswer.optionId()).isEqualTo("prod");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/products/" + productId + "/ask/run-1")).andExpect(status().isNoContent());
        assertThat(agent.cancelled).isEqualTo("run-1");
    }
}
