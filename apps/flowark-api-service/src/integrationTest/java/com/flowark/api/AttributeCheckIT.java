package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.FakeAgentConfig.FakeAgent;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
import com.flowark.model.attributes.AttributeCheckRequest;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import com.flowark.model.settings.ConnectorRequest;
import com.flowark.model.system.SystemRequest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * Attributes &amp; Tools, "Check all systems": a system's own log search is run through the tool's read-only
 * connector, so wrong attributes show per system without pasting a sample log for each one.
 */
@Import(FakeAgentConfig.class)
@TestPropertySource(properties = "flowark.agent.url=http://agent.invalid")
class AttributeCheckIT extends AbstractApiIT {

    @Autowired
    private FakeAgent agent;

    private long organizationId;
    private long productId;
    private long prod;
    private long test;
    private long dynatrace;
    private long kibana;
    private long api;
    private long batch;

    @BeforeEach
    void setUp() throws Exception {
        agent.reset();
        productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        test = environment(productId, "test");
        dynatrace = tool(productId, "Dynatrace", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        kibana = tool(productId, "Kibana", "elastic", prod, "https://kibana.example.com/");
        long aks = platform(productId, "AKS", prod);
        api = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null, aks,
                "application", List.of(
                        entry(dynatrace, "k8s.deployment.name", "payment-api"),
                        entry(kibana, "kubernetes.deployment.name", "payment-api")), null, null));
        batch = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Settlement Batch", null,
                aks, "application", List.of(entry(dynatrace, "k8s.deployment.name", "settlement-batch")), null, null));
    }

    private AttributeEntry entry(long toolId, String name, String value) {
        return new AttributeEntry(null, toolId, null,
                List.of(new AttributeField(null, null, null, name, value, AttributeRole.APPLICATION)));
    }

    private void connect(long toolId, Operation... operations) throws Exception {
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + toolId, new ConnectorRequest(Transport.CLI,
                List.of(operations), null, null, null, null, "env:FLOWARK_DT_READ_TOKEN")).andExpect(status().isOk());
    }

    private void readingOn(long environmentId) throws Exception {
        putJson("/api/v1/organizations/" + organizationId + "/ai-model", new AiModelSettings(
                List.of(new EnvironmentSwitch(environmentId, null, true)), new InvestigationLimits(45, 25), null, null,
                null)).andExpect(status().isOk());
    }

    private JsonNode check(long systemId, AttributeCheckRequest request) throws Exception {
        return json(postJson("/api/v1/products/" + productId + "/systems/" + systemId + "/attributes/check", request)
                .andExpect(status().isOk()));
    }

    private JsonNode of(JsonNode result, long toolId) {
        for (JsonNode c : result.get("checks")) {
            if (c.get("toolId").asLong() == toolId) {
                return c;
            }
        }
        throw new AssertionError("no check for tool " + toolId + " in " + result);
    }

    @Test
    void shouldRunTheSystemsOwnSearchAndSayLogsWereFound() throws Exception {
        connect(dynatrace, Operation.SEARCH_LOGS);
        readingOn(prod);
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", true, "Dynatrace: the search found 42 records", 420,
                1, 42);
        JsonNode result = check(api, new AttributeCheckRequest(prod, null, null));
        assertThat(result.get("systemName").asText()).isEqualTo("Payment API");
        assertThat(result.get("windowMinutes").asInt()).isEqualTo(1440);
        JsonNode found = of(result, dynatrace);
        assertThat(found.get("status").asText()).isEqualTo("found");
        assertThat(found.get("count").asInt()).isEqualTo(42);
        assertThat(found.get("vendor").asText()).isEqualTo("dynatrace");
        assertThat(found.get("durationMs").asLong()).isEqualTo(420);
        // the search is the one built from the system's attributes, sent as it is, with the window and no secret
        assertThat(found.get("query").asText()).contains("k8s.deployment.name").contains("payment-api");
        assertThat(agent.lastTest.query()).isEqualTo(found.get("query").asText());
        assertThat(agent.lastTest.runId()).startsWith("check-");
        assertThat(Duration.between(agent.lastTest.window().from(), agent.lastTest.window().to()))
                .isEqualTo(Duration.ofMinutes(1440));
        assertThat(agent.lastTest.connector().secretRef()).isEqualTo("env:FLOWARK_DT_READ_TOKEN");
    }

    @Test
    void shouldSayNothingWasFoundWhenTheSearchRunsAndMatchesNothing() throws Exception {
        connect(dynatrace, Operation.SEARCH_LOGS);
        readingOn(prod);
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", true, "Dynatrace: the search found nothing", 310, 0,
                0);
        JsonNode none = of(check(batch, new AttributeCheckRequest(prod, null, 60)), dynatrace);
        assertThat(none.get("status").asText()).isEqualTo("none");
        assertThat(none.get("count").asInt()).isZero();
        assertThat(Duration.between(agent.lastTest.window().from(), agent.lastTest.window().to()))
                .isEqualTo(Duration.ofMinutes(60));
    }

    @Test
    void shouldSayTheSearchFailedWithTheToolsReasonOrWhenTheAgentServiceIsDown() throws Exception {
        connect(dynatrace, Operation.SEARCH_LOGS);
        readingOn(prod);
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", false, "Dynatrace: unknown field k8s.deploy", 90,
                null);
        JsonNode failed = of(check(api, new AttributeCheckRequest(prod, null, null)), dynatrace);
        assertThat(failed.get("status").asText()).isEqualTo("failed");
        assertThat(failed.get("message").asText()).contains("unknown field");
        assertThat(failed.has("count")).isFalse();
        agent.failure = new AgentUnavailableException("The agent service answered 500");
        JsonNode down = of(check(api, new AttributeCheckRequest(prod, null, null)), dynatrace);
        assertThat(down.get("status").asText()).isEqualTo("failed");
        assertThat(down.get("message").asText()).contains("agent service");
    }

    @Test
    void shouldNotReadAToolWithoutAnAdapterOrWithoutAConnection() throws Exception {
        readingOn(prod);
        JsonNode result = check(api, new AttributeCheckRequest(prod, null, null));
        JsonNode elastic = of(result, kibana);
        assertThat(elastic.get("status").asText()).isEqualTo("not_checked");
        assertThat(elastic.get("message").asText()).contains("Dynatrace, Datadog and Splunk").contains("Kibana");
        assertThat(elastic.get("query").asText()).contains("payment-api");
        JsonNode unconnected = of(result, dynatrace);
        assertThat(unconnected.get("status").asText()).isEqualTo("not_checked");
        assertThat(unconnected.get("message").asText()).contains("No connection").contains("Connectors");
        assertThat(agent.lastTest).isNull();
    }

    @Test
    void shouldNotReadWhenReadingIsOffForTheEnvironmentOrTheProductIsLinksOnly() throws Exception {
        connect(dynatrace, Operation.SEARCH_LOGS);
        JsonNode off = of(check(api, new AttributeCheckRequest(prod, null, null)), dynatrace);
        assertThat(off.get("status").asText()).isEqualTo("not_checked");
        assertThat(off.get("message").asText()).contains("switched off").contains("AI model");

        readingOn(prod);
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, null,
                InvestigationMode.LINKS_ONLY, null, null, null)).andExpect(status().isOk());
        JsonNode linksOnly = of(check(api, new AttributeCheckRequest(prod, null, null)), dynatrace);
        assertThat(linksOnly.get("status").asText()).isEqualTo("not_checked");
        assertThat(linksOnly.get("message").asText()).contains("Links-Only");
        assertThat(agent.lastTest).isNull();
    }

    @Test
    void shouldAnswerWithAMessageAndNoChecksForASystemThatIsNotDeployedInTheEnvironment() throws Exception {
        connect(dynatrace, Operation.SEARCH_LOGS);
        readingOn(prod);
        JsonNode result = check(api, new AttributeCheckRequest(test, null, null));
        assertThat(result.get("checks")).isEmpty();
        assertThat(result.get("message").asText()).contains("not available in environment");
        assertThat(agent.lastTest).isNull();
    }

    @Test
    void shouldRejectAWindowOutOfRangeAndAnUnknownSystemAndStoreNothing() throws Exception {
        postJson("/api/v1/products/" + productId + "/systems/" + api + "/attributes/check",
                new AttributeCheckRequest(prod, null, 2)).andExpect(status().isBadRequest());
        postJson("/api/v1/products/" + productId + "/systems/" + api + "/attributes/check",
                new AttributeCheckRequest(null, null, null)).andExpect(status().isBadRequest());
        postJson("/api/v1/products/" + productId + "/systems/999999/attributes/check",
                new AttributeCheckRequest(prod, null, null)).andExpect(status().isNotFound());
        // a check changes nothing: the system reads back as it was saved
        connect(dynatrace, Operation.SEARCH_LOGS);
        readingOn(prod);
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", true, "Dynatrace: the search found 1 record", 10, 1,
                1);
        JsonNode before = json(mvc.perform(get("/api/v1/products/" + productId + "/systems/" + api)));
        check(api, new AttributeCheckRequest(prod, null, null));
        assertThat(json(mvc.perform(get("/api/v1/products/" + productId + "/systems/" + api)))).isEqualTo(before);
    }
}
