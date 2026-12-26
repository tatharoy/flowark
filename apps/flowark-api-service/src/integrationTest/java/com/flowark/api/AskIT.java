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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** Ask: gates, relaying validated events, the links fallback, spend and the run token. The agent service is a fake. */
@ExtendWith(OutputCaptureExtension.class)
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
    /** The agent trails (`trace` events) of the last ask; the event lists of the tests leave them out. */
    private final List<JsonNode> trails = new ArrayList<>();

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
        mode(InvestigationMode.LINKS_ONLY);
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("data").get("reason").asText()).isEqualTo("mode_links_only");
        assertThat(events.get(0).get("data").get("message").asText()).contains("Links-Only").contains("AI Assisted");
        assertThat(events.get(0).get("data").get("result").get("mode").asText()).isEqualTo("A");
        assertThat(agent.lastRun).isNull();
    }

    @Test
    void shouldSendATrailAfterTheLinksFallbackSayingWhyNoAgentRan() throws Exception {
        mode(InvestigationMode.AI_ASSISTED);
        ask(question("ord-1", workflowId));
        assertThat(trails).hasSize(1);
        JsonNode trail = trails.get(0).get("data");
        assertThat(trail.get("status").asText()).isEqualTo("fallback");
        assertThat(trail.get("reason").asText()).contains("switched off");
        assertThat(trail.get("spans")).extracting(s -> s.get("name").asText())
                .containsExactly("Request received", "No agent ran: ai_disabled");
        assertThat(trail.get("tokens").get("input").asInt()).isZero();
    }

    @Test
    void shouldRelayTheAgentTrailOfARunAsItsLastEvent() throws Exception {
        aiOn(null);
        ObjectNode trace = mapper.createObjectNode().put("status", "answered").put("startedAt", "2026-11-05T09:30:00Z")
                .put("durationMs", 1200).put("reads", 1);
        trace.putObject("tokens").put("input", 10).put("output", 2);
        trace.putArray("spans").addObject().put("id", "s1").put("kind", "request").put("name", "Request received")
                .put("startMs", 0).put("durationMs", 0).put("status", "ok");
        script(event(0, "system_result", finding("ok")), event(1, "trace", trace));
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("system_result");
        assertThat(trails).hasSize(1);
        assertThat(trails.get(0).get("data").get("durationMs").asInt()).isEqualTo(1200);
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
        assertThat(started.getResponse().getHeader("X-Accel-Buffering")).as("a proxy must not buffer the stream").isEqualTo("no");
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

    private ObjectNode clarify(int seq, String question, int index) {
        ObjectNode data = mapper.createObjectNode().put("version", "flowark/v1").put("runId", "x").put("question", question)
                .put("index", index).put("max", 4).put("allowText", true);
        data.putArray("options").addObject().put("id", "a").put("label", "Payment API");
        data.withArray("options").addObject().put("id", "b").put("label", "Order API");
        return event(seq, "clarify", data);
    }

    private org.springframework.test.web.servlet.ResultActions answerTo(String runId, String body) throws Exception {
        return mvc.perform(post("/api/v1/products/" + productId + "/ask/" + runId + "/clarification")
                .contentType("application/json").content(body));
    }

    @Test
    void shouldRelayTwoClarifyingQuestionsOfOneRunInOrder() throws Exception {
        aiOn(null);
        script(clarify(0, "Which workflow?", 1), clarify(1, "Which system?", 2));
        List<JsonNode> events = ask(question(null, null));
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("clarify", "clarify");
        assertThat(events.get(0).get("data").get("question").asText()).isEqualTo("Which workflow?");
        assertThat(events.get(1).get("data").get("question").asText()).isEqualTo("Which system?");
        assertThat(events.get(1).get("data").get("index").asInt()).isEqualTo(2);
        assertThat(events.get(1).get("data").get("max").asInt()).isEqualTo(4);
        assertThat(events.get(1).get("data").get("allowText").asBoolean()).isTrue();
    }

    @Test
    void shouldForwardEveryAnswerOfARunWithTheOptionIdOrTheText() throws Exception {
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"optionId\":\"a\"}")
                .andExpect(status().isAccepted());
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"optionId\":\"other\","
                + "\"text\":\"the nightly settlement batch\"}").andExpect(status().isAccepted());
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"text\":\"only text\"}")
                .andExpect(status().isAccepted());
        assertThat(agent.answers).hasSize(3);
        assertThat(agent.answers.get(0).optionId()).isEqualTo("a");
        assertThat(agent.answers.get(0).text()).isNull();
        assertThat(agent.answers.get(1).optionId()).isEqualTo("other");
        assertThat(agent.answers.get(1).text()).isEqualTo("the nightly settlement batch");
        assertThat(agent.answers.get(2).optionId()).isEqualTo("other");
        assertThat(agent.answers.get(2).text()).isEqualTo("only text");
        assertThat(agent.answers).allSatisfy(a -> assertThat(a.runId()).isEqualTo("run-1"));
    }

    @Test
    void shouldRefuseAnAnswerWithNeitherAnOptionNorText() throws Exception {
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\"}").andExpect(status().isBadRequest());
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"optionId\":\"  \",\"text\":\"   \"}")
                .andExpect(status().isBadRequest());
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"text\":\"<b></b>\"}")
                .andExpect(status().isBadRequest());
        assertThat(agent.answers).isEmpty();
    }

    @Test
    void shouldRefuseATypedAnswerOfMoreThan300Characters() throws Exception {
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"optionId\":\"other\",\"text\":\""
                + "x".repeat(301) + "\"}").andExpect(status().isBadRequest());
        assertThat(agent.answers).isEmpty();
    }

    @Test
    void shouldStripHtmlFromTheTypedAnswerAndNeverLogIt(CapturedOutput output) throws Exception {
        answerTo("run-1", "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"optionId\":\"other\","
                + "\"text\":\"<b>the</b> secret batch <script>alert(1)</script>\"}").andExpect(status().isAccepted());
        assertThat(agent.lastAnswer.text()).isEqualTo("the secret batch alert(1)");
        assertThat(output.getAll()).doesNotContain("secret batch").contains("clarification answer of 25 characters");
    }

    @Test
    void shouldFallBackToLinksWhenTheAgentFailsAfterAClarifyingQuestionWithoutAnyResult() throws Exception {
        aiOn(null);
        script(clarify(0, "Which workflow?", 1));
        agent.failure = new AgentUnavailableException("connection reset");
        List<JsonNode> events = ask(question("ord-1", workflowId));
        assertThat(events).extracting(e -> e.get("type").asText()).containsExactly("clarify", "fallback");
        assertThat(events.get(1).get("data").get("reason").asText()).isEqualTo("agent_unavailable");
        assertThat(events.get(1).get("seq").asInt()).isEqualTo(1);
        assertThat(events.get(1).get("data").get("result").get("links")).isNotEmpty();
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
