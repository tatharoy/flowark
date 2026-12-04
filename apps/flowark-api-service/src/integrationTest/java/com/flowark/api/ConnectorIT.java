package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.FakeAgentConfig.FakeAgent;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
import com.flowark.model.settings.ConnectorRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** Settings → Connectors: one row per tool, saved as a reference to a read-only credential, with a test read. */
@Import(FakeAgentConfig.class)
@TestPropertySource(properties = "flowark.agent.url=http://agent.invalid")
class ConnectorIT extends AbstractApiIT {

    @Autowired
    private FakeAgent agent;

    private long organizationId;
    private long productId;
    private long logs;
    private long apm;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        agent.reset();
        productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        long prod = environment(productId, "production");
        logs = tool(productId, "Dynatrace Logs", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        apm = tool(productId, "Dynatrace APM", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        base = "/api/v1/organizations/" + organizationId + "/connectors";
    }

    private ConnectorRequest cli(String secretRef, Operation... operations) {
        return new ConnectorRequest(Transport.CLI, List.of(operations), null, null, null, null, secretRef);
    }

    private JsonNode row(JsonNode list, long toolId) {
        for (JsonNode r : list) {
            if (r.get("toolId").asLong() == toolId) {
                return r;
            }
        }
        throw new AssertionError("no row for tool " + toolId);
    }

    @Test
    void shouldListEveryToolOfTheOrganizationAsNotConfiguredAtFirst() throws Exception {
        JsonNode list = json(mvc.perform(get(base)).andExpect(status().isOk()));
        assertThat(list).hasSize(2);
        JsonNode first = row(list, logs);
        assertThat(first.get("toolName").asText()).isEqualTo("Dynatrace Logs");
        assertThat(first.get("vendor").asText()).isEqualTo("dynatrace");
        assertThat(first.get("configured").asBoolean()).isFalse();
        assertThat(first.get("capabilities")).isEmpty();
        assertThat(first.has("transport")).isFalse();
    }

    @Test
    void shouldSaveAConnectorAndListItWithTheVendorAndTheReference() throws Exception {
        JsonNode saved = json(putJson(base + "/" + logs, new ConnectorRequest(Transport.CLI,
                List.of(Operation.SEARCH_LOGS, Operation.RUN_PANEL_QUERY, Operation.SEARCH_LOGS), 3, 60, "0.40.0", null,
                "env:FLOWARK_DT_READ_TOKEN")).andExpect(status().isOk()));
        assertThat(saved.get("configured").asBoolean()).isTrue();
        assertThat(saved.get("transport").asText()).isEqualTo("cli");
        assertThat(saved.get("capabilities")).extracting(JsonNode::asText).containsExactly("search_logs", "run_panel_query");
        assertThat(saved.get("maxConcurrent").asInt()).isEqualTo(3);
        assertThat(saved.get("rateLimitPerMinute").asInt()).isEqualTo(60);
        assertThat(saved.get("cliVersion").asText()).isEqualTo("0.40.0");
        assertThat(saved.get("secretRef").asText()).isEqualTo("env:FLOWARK_DT_READ_TOKEN");
        assertThat(saved.get("vendor").asText()).isEqualTo("dynatrace");
        JsonNode list = json(mvc.perform(get(base)).andExpect(status().isOk()));
        assertThat(row(list, logs).get("configured").asBoolean()).isTrue();
        assertThat(row(list, apm).get("configured").asBoolean()).isFalse();
    }

    @Test
    void shouldReplaceAnExistingConnector() throws Exception {
        putJson(base + "/" + logs, cli("env:A", Operation.SEARCH_LOGS)).andExpect(status().isOk());
        JsonNode replaced = json(putJson(base + "/" + logs, new ConnectorRequest(Transport.MCP,
                List.of(Operation.GET_TRACE), null, null, null, "https://mcp.example.com", "vault:secret/flowark/dt"))
                .andExpect(status().isOk()));
        assertThat(replaced.get("transport").asText()).isEqualTo("mcp");
        assertThat(replaced.get("mcpUrl").asText()).isEqualTo("https://mcp.example.com");
        assertThat(replaced.get("capabilities")).extracting(JsonNode::asText).containsExactly("get_trace");
        assertThat(json(mvc.perform(get(base))).size()).isEqualTo(2);
    }

    @Test
    void shouldDropTheMcpAddressWhenTheTransportIsCli() throws Exception {
        JsonNode saved = json(putJson(base + "/" + logs, new ConnectorRequest(Transport.CLI, List.of(Operation.SEARCH_LOGS),
                null, null, null, "https://ignored.example.com", "env:A")).andExpect(status().isOk()));
        assertThat(saved.has("mcpUrl")).isFalse();
    }

    @Test
    void shouldRefuseATokenOrKeyInsteadOfAReference() throws Exception {
        for (String secret : List.of("dt0s16.ABCDEFGH.0123456789", "dt0c01.ABCDEFGH.0123", "sk-ant-api03-abcdef", "xoxb-123-456",
                "ghp_abcdefghijklmnop", "AKIAIOSFODNN7EXAMPLE", "env:dt0s16.ABCDEFGH.0123456789", "env:" + "x".repeat(300))) {
            JsonNode error = json(putJson(base + "/" + logs, cli(secret, Operation.SEARCH_LOGS))
                    .andExpect(status().isBadRequest()));
            assertThat(error.get("message").asText()).as(secret).contains("never the secret");
            assertThat(error.toString()).as("the refused value is not echoed back").doesNotContain(secret);
        }
        assertThat(row(json(mvc.perform(get(base))), logs).get("configured").asBoolean()).isFalse();
    }

    @Test
    void shouldRefuseAValueThatIsNotAReference() throws Exception {
        for (String bad : List.of("my-token", "env:", "http://vault/secret", "env: spaced")) {
            putJson(base + "/" + logs, cli(bad, Operation.SEARCH_LOGS)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void shouldAcceptEveryKindOfReference() throws Exception {
        for (String ok : List.of("env:NAME", "file:/run/secrets/dt", "vault:secret/flowark/dt#token", "aws-sm:flowark/dt",
                "azure-kv:flowark-kv/dt", "gcp-sm:projects/1/secrets/dt", "cyberark:Safe/Account")) {
            putJson(base + "/" + logs, cli(ok, Operation.SEARCH_LOGS)).andExpect(status().isOk());
        }
    }

    @Test
    void shouldRequireAnMcpAddressAndAtLeastOneKnownOperation() throws Exception {
        putJson(base + "/" + logs, new ConnectorRequest(Transport.MCP, List.of(Operation.SEARCH_LOGS), null, null, null, null,
                "env:A")).andExpect(status().isBadRequest());
        putJson(base + "/" + logs, cli("env:A")).andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base + "/" + logs)
                .contentType("application/json").content("{\"transport\":\"cli\",\"capabilities\":[\"write_logs\"],"
                        + "\"secretRef\":\"env:A\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldDeleteAConnectorAndKeepTheTool() throws Exception {
        putJson(base + "/" + logs, cli("env:A", Operation.SEARCH_LOGS)).andExpect(status().isOk());
        mvc.perform(delete(base + "/" + logs)).andExpect(status().isNoContent());
        mvc.perform(delete(base + "/" + logs)).andExpect(status().isNoContent());
        JsonNode list = json(mvc.perform(get(base)));
        assertThat(list).hasSize(2);
        assertThat(row(list, logs).get("configured").asBoolean()).isFalse();
    }

    @Test
    void shouldReturn404ForAnUnknownOrganizationOrATool() throws Exception {
        mvc.perform(get("/api/v1/organizations/999999/connectors")).andExpect(status().isNotFound());
        putJson(base + "/999999", cli("env:A", Operation.SEARCH_LOGS)).andExpect(status().isNotFound());
        mvc.perform(delete(base + "/999999")).andExpect(status().isNotFound());
        mvc.perform(post(base + "/999999/test")).andExpect(status().isNotFound());
    }

    @Test
    void shouldNotSeeAToolOfAnotherOrganization() throws Exception {
        long otherProduct = product("Other");
        long otherEnv = environment(otherProduct, "production");
        long foreign = tool(otherProduct, "Foreign", "splunk", otherEnv, "https://splunk.example.com/");
        putJson(base + "/" + foreign, cli("env:A", Operation.SEARCH_LOGS)).andExpect(status().isNotFound());
    }

    @Test
    void shouldTryAReadThroughTheAgentServiceAndShowTheAnswerOnce() throws Exception {
        putJson(base + "/" + logs, new ConnectorRequest(Transport.CLI, List.of(Operation.SEARCH_LOGS), 2, null, "0.40.0", null,
                "env:FLOWARK_DT_READ_TOKEN")).andExpect(status().isOk());
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", true, "Dynatrace: read worked (1 row)", 420, 1);
        JsonNode result = json(mvc.perform(post(base + "/" + logs + "/test")).andExpect(status().isOk()));
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(result.get("message").asText()).isEqualTo("Dynatrace: read worked (1 row)");
        assertThat(result.get("durationMs").asLong()).isEqualTo(420);
        assertThat(agent.lastTest.connector().tool()).isEqualTo("Dynatrace Logs");
        assertThat(agent.lastTest.connector().vendor()).isEqualTo("dynatrace");
        assertThat(agent.lastTest.connector().secretRef()).isEqualTo("env:FLOWARK_DT_READ_TOKEN");
        assertThat(agent.lastTest.version()).isEqualTo("flowark/v1");
    }

    @Test
    void shouldAnswerOkFalseWhenTheReadFailsOrTheAgentServiceIsDown() throws Exception {
        putJson(base + "/" + logs, cli("env:A", Operation.SEARCH_LOGS)).andExpect(status().isOk());
        agent.testResult = new ConnectorTestResult("flowark/v1", "x", false, "Dynatrace: insufficient_scope", 90, null);
        JsonNode failed = json(mvc.perform(post(base + "/" + logs + "/test")).andExpect(status().isOk()));
        assertThat(failed.get("ok").asBoolean()).isFalse();
        assertThat(failed.get("message").asText()).isEqualTo("Dynatrace: insufficient_scope");
        agent.failure = new AgentUnavailableException("The agent service answered 500");
        JsonNode down = json(mvc.perform(post(base + "/" + logs + "/test")).andExpect(status().isOk()));
        assertThat(down.get("ok").asBoolean()).isFalse();
        assertThat(down.get("message").asText()).contains("could not run the test").contains("500");
    }

    @Test
    void shouldAnswerOkFalseWhenTheToolHasNoConnector() throws Exception {
        JsonNode result = json(mvc.perform(post(base + "/" + apm + "/test")).andExpect(status().isOk()));
        assertThat(result.get("ok").asBoolean()).isFalse();
        assertThat(result.get("message").asText()).contains("save one first");
        assertThat(agent.lastTest).isNull();
    }
}
