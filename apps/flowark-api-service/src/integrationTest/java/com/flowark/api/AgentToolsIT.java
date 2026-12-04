package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.support.RunTokenService;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import com.flowark.model.agent.FlowarkTools.GetConnectorsRequest;
import com.flowark.model.agent.FlowarkTools.GetQueriesRequest;
import com.flowark.model.agent.FlowarkTools.GetSystemContextRequest;
import com.flowark.model.agent.FlowarkTools.GetWorkflowRequest;
import com.flowark.model.agent.FlowarkTools.ListScopeRequest;
import com.flowark.model.context.Dashboard;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.system.SystemRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** The Flowark tools the agent service calls back, authenticated with the signed run token. */
@TestPropertySource(properties = {"flowark.agent.connectors[0].tool=Splunk", "flowark.agent.connectors[0].transport=cli",
        "flowark.agent.connectors[0].capabilities[0]=search_logs",
        "flowark.agent.connectors[0].secret-ref=vault:secret/flowark/splunk-ro"})
class AgentToolsIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/internal/agent-tools/";
    private static final String V = "flowark/v1";

    @Autowired
    private RunTokenService tokens;

    private long productId;
    private long prod;
    private long api;
    private long db;
    private long external;
    private long workflowId;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production");
        long splunk = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com/");
        long aks = platform(productId, "AKS", prod);
        api = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null, aks,
                "application", List.of(toolEntry(splunk)), null, Map.of("logIndex", "payments",
                "identifierField", "orderId")));
        db = system(productId, "Payments DB", "database", splunk, aks);
        external = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Customer API", null, aks,
                "application", null, null, Map.of("boundary", "external")));
        workflowId = workflowId(productId, workflow("Create Payment", api, List.of(api, db),
                List.of(connection(api, db, true))));
        token = tokens.issue("run-1", productId, prod);
    }

    private ResultActions call(String tool, String bearer, Object body) throws Exception {
        var builder = post(BASE + tool);
        if (bearer != null) {
            builder = builder.header("Authorization", "Bearer " + bearer);
        }
        return send(builder, body);
    }

    @Test
    void shouldRefuseCallsWithoutAValidRunToken() throws Exception {
        ListScopeRequest body = new ListScopeRequest(V, "run-1", null);
        call("list_scope", null, body).andExpect(status().isUnauthorized());
        call("list_scope", "garbage", body).andExpect(status().isUnauthorized());
        call("list_scope", tokens.issue("run-2", productId, prod), body).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "list_scope").header("Authorization", "Basic abc")
                .contentType("application/json").content(mapper.writeValueAsString(body)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldListTheScopeOfTheRunsProduct() throws Exception {
        JsonNode scope = json(call("list_scope", token, new ListScopeRequest(V, "run-1", null))
                .andExpect(status().isOk()));
        assertThat(scope.get("environments").get(0).get("name").asText()).isEqualTo("production");
        assertThat(scope.get("systems")).hasSize(3);
        assertThat(scope.get("workflows").get(0).get("name").asText()).isEqualTo("Create Payment");
        assertThat(scope.get("workflows").get(0).get("systemIds")).hasSize(2);
        JsonNode customer = null;
        for (JsonNode s : scope.get("systems")) {
            if (s.get("id").asLong() == external) {
                customer = s;
            }
        }
        assertThat(customer.get("boundary").asText()).isEqualTo("external");
        assertThat(customer.get("restricted").asBoolean()).isFalse();
        JsonNode narrowed = json(call("list_scope", token, new ListScopeRequest(V, "run-1", "payment"))
                .andExpect(status().isOk()));
        assertThat(narrowed.get("systems")).hasSize(2);
        assertThat(narrowed.get("workflows")).hasSize(1);
    }

    @Test
    void shouldReturnAWorkflowWithItsConnections() throws Exception {
        JsonNode workflow = json(call("get_workflow", token, new GetWorkflowRequest(V, "run-1", workflowId))
                .andExpect(status().isOk()));
        assertThat(workflow.get("name").asText()).isEqualTo("Create Payment");
        assertThat(workflow.get("entryPoint").get("systemId").asLong()).isEqualTo(api);
        assertThat(workflow.get("systems")).hasSize(2);
        assertThat(workflow.get("connections")).hasSize(1);
        assertThat(workflow.get("connections").get(0).get("fromSystemId").asLong()).isEqualTo(api);
        call("get_workflow", token, new GetWorkflowRequest(V, "run-1", 999999L)).andExpect(status().isNotFound());
    }

    @Test
    void shouldReturnTheExactQueriesTheLinkingEngineBuilds() throws Exception {
        JsonNode queries = json(call("get_queries", token, new GetQueriesRequest(V, "run-1", "ord-2026-7f3a",
                workflowId, null, null, new Window(Instant.parse("2026-10-28T10:00:00Z"),
                Instant.parse("2026-10-28T11:00:00Z")), false, null)).andExpect(status().isOk()));
        assertThat(queries.get("mode").asText()).isEqualTo("A");
        assertThat(queries.get("environment").asText()).isEqualTo("production");
        JsonNode first = queries.get("systems").get(0);
        assertThat(first.get("systemName").asText()).isEqualTo("Payment API");
        JsonNode query = first.get("queries").get(0);
        assertThat(query.get("tool").asText()).isEqualTo("Splunk");
        assertThat(query.get("query").asText()).contains("ord-2026-7f3a").contains("payments");
        assertThat(query.get("queryId").asText()).startsWith("q-" + api + "-splunk");
        assertThat(query.get("url").asText()).startsWith("https://splunk.example.com/");
        assertThat(queries.get("window").get("from").asText()).isEqualTo("2026-10-28T10:00:00Z");
    }

    @Test
    void shouldReturnQueriesForAnIdentifierOnly() throws Exception {
        JsonNode queries = json(call("get_queries", token, new GetQueriesRequest(V, "run-1", "ord-1", null, null,
                null, null, true, null)).andExpect(status().isOk()));
        assertThat(queries.get("mode").asText()).isEqualTo("B");
        assertThat(queries.get("aggregated").get("tool").asText()).isEqualTo("Splunk");
    }

    @Test
    void shouldReturnASystemsContext() throws Exception {
        JsonNode context = json(call("get_system_context", token, new GetSystemContextRequest(V, "run-1", api, null))
                .andExpect(status().isOk()));
        assertThat(context.get("name").asText()).isEqualTo("Payment API");
        assertThat(context.get("boundary").asText()).isEqualTo("internal");
        assertThat(context.get("tools")).extracting(JsonNode::asText).contains("Splunk");
        assertThat(context.get("fields")).isNotEmpty();
        call("get_system_context", token, new GetSystemContextRequest(V, "run-1", 999999L, null))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldGiveEachDashboardAMachineReadableRefFromItsUrlAndTheToolsVendor() throws Exception {
        long grafana = tool(productId, "Grafana", "grafana", prod, "https://grafana.example.com/");
        long aks = platform(productId, "AKS lag", prod);
        long consumer = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Kafka Consumer", null, aks,
                "application", null, List.of(
                new Dashboard("Kafka lag", "https://grafana.example.com/d/kafka-lag-uid/kafka-lag?orgId=1", null, grafana, null,
                        null, null, null, null),
                new Dashboard("Notes", "https://wiki.example.com/page", null, null, "Grafana", null, null, null, null)), null));
        JsonNode context = json(call("get_system_context", token, new GetSystemContextRequest(V, "run-1", consumer, null))
                .andExpect(status().isOk()));
        JsonNode lag = context.get("dashboards").get(0);
        assertThat(lag.get("name").asText()).isEqualTo("Kafka lag");
        assertThat(lag.get("ref").asText()).isEqualTo("kafka-lag-uid");
        assertThat(lag.get("url").asText()).startsWith("https://grafana.example.com/d/");
        assertThat(context.get("dashboards").get(1).has("ref")).as("a URL without a uid keeps no ref").isFalse();
    }

    @Test
    void shouldReturnTheConnectorsWithOnlyTheSecretReference() throws Exception {
        JsonNode connectors = json(call("get_connectors", token, new GetConnectorsRequest(V, "run-1"))
                .andExpect(status().isOk()));
        JsonNode splunk = connectors.get("connectors").get(0);
        assertThat(splunk.get("tool").asText()).isEqualTo("Splunk");
        assertThat(splunk.get("transport").asText()).isEqualTo("cli");
        assertThat(splunk.get("capabilities").get(0).asText()).isEqualTo("search_logs");
        assertThat(splunk.get("secretRef").asText()).isEqualTo("vault:secret/flowark/splunk-ro");
    }

    @Test
    void shouldSearchAnObjectIdAsFreeTextWhenOnlyTheServiceIsMapped() throws Exception {
        long dynatrace = tool(productId, "Dynatrace Logs", "dynatrace", prod, "https://abc12345.apps.dynatrace.com");
        long platform = platform(productId, "Minikube", prod);
        long gateway = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Order Gateway", null,
                platform, "application", List.of(new AttributeEntry(null, dynatrace, null, List.of(
                new AttributeField(null, null, null, "service.name", "order-gateway", AttributeRole.SERVICE)))), null,
                null));
        JsonNode queries = json(call("get_queries", token, new GetQueriesRequest(V, "run-1", "ORD-F58611", null, gateway,
                null, new Window(Instant.parse("2026-10-28T10:00:00Z"), Instant.parse("2026-10-28T11:00:00Z")), false,
                IdentifierRole.OBJECT_ID)).andExpect(status().isOk()));
        String query = null;
        for (JsonNode q : queries.get("systems").get(0).get("queries")) {
            if ("Dynatrace Logs".equals(q.get("tool").asText())) {
                query = q.get("query").asText();
            }
        }
        assertThat(query).contains("service.name == \"order-gateway\"").contains("contains(content, \"ORD-F58611\")")
                .doesNotContain("correlationId").doesNotContain("objectId");
        JsonNode asCorrelation = json(call("get_queries", token, new GetQueriesRequest(V, "run-1", "gen-1-5-order", null,
                gateway, null, null, false, IdentifierRole.CORRELATION_ID)).andExpect(status().isOk()));
        assertThat(asCorrelation.get("systems").get(0).get("queries").toString()).contains("correlationId ==")
                .doesNotContain("contains(content");
    }
}
