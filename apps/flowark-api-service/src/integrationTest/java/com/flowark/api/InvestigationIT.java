package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InvestigationIT extends AbstractApiIT {

    private static final Instant FROM = Instant.parse("2026-10-28T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-28T11:00:00Z");

    private long productId;
    private long prod;
    private long staging;
    private long splunk;
    private long datadog;
    private long api;
    private long db;
    private long lambda;
    private long workflowId;
    private String url;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production");
        staging = environment(productId, "staging");
        splunk = tool(productId, "Splunk", ToolVendor.SPLUNK, prod, "https://splunk.example.com/");
        datadog = tool(productId, "Datadog", ToolVendor.DATADOG, prod, "https://app.datadoghq.com");
        api = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null,
                SystemType.MICROSERVICE, null, null, null, splunk, "payments", "orderId", null, null, null, null,
                null, Set.of(prod, staging)));
        db = system(productId, "Payments DB", SystemType.DATABASE, datadog, prod);
        lambda = system(productId, "Fraud Lambda", SystemType.LAMBDA, null, prod);
        workflowId = workflowId(productId, workflow("Create Payment", api, List.of(api, db, lambda),
                List.of(connection(api, db, true), connection(db, lambda, true))));
        url = "/api/v1/products/" + productId + "/investigations";
    }

    private JsonNode call(InvestigationRequest request) throws Exception {
        return json(postJson(url, request).andExpect(status().isOk()));
    }

    @Test
    void shouldReturnLinkPerSystemInScopeWithIdentifierTimeRangeAndLoginUrl() throws Exception {
        JsonNode result = call(new InvestigationRequest("ord-2026-7f3a", workflowId, null, prod, FROM, TO));
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(result.get("links")).hasSize(2);
        JsonNode first = result.get("links").get(0);
        assertThat(first.get("systemName").asText()).isEqualTo("Payment API");
        assertThat(first.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(first.get("loginUrl").asText()).isEqualTo("https://splunk.example.com/");
        assertThat(first.get("url").asText())
                .startsWith("https://splunk.example.com/en-US/app/search/search?q=search%20index%3Dpayments%20")
                .contains("orderId%3D%22ord-2026-7f3a%22")
                .contains("earliest=2026-10-28T10%3A00%3A00Z")
                .contains("latest=2026-10-28T11%3A00%3A00Z");
        assertThat(first.get("unresolvedVariables")).isEmpty();
        JsonNode second = result.get("links").get(1);
        assertThat(second.get("url").asText()).startsWith("https://app.datadoghq.com/logs?query=correlationId%3A"
                + "ord-2026-7f3a&from_ts=" + FROM.toEpochMilli());
    }

    @Test
    void shouldReportSystemsWithoutAToolInMissingLinks() throws Exception {
        JsonNode result = call(new InvestigationRequest("x", workflowId, null, prod, FROM, TO));
        assertThat(result.get("missingLinks")).hasSize(1);
        assertThat(result.get("missingLinks").get(0).get("systemName").asText()).isEqualTo("Fraud Lambda");
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("No tool configured");
    }

    @Test
    void shouldReportSystemsThatDoNotRunInTheEnvironmentOrToolsWithoutBaseUrl() throws Exception {
        JsonNode result = call(new InvestigationRequest("x", workflowId, null, staging, FROM, TO));
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("missingLinks")).hasSize(3);
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("staging");

        long stagingTool = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Kibana",
                ToolCategory.LOGGING, ToolVendor.ELK, null, null, null, List.of()));
        long noBase = system(productId, "No Base", SystemType.CACHE, stagingTool, prod);
        JsonNode single = call(new InvestigationRequest("x", null, noBase, prod, FROM, TO));
        assertThat(single.get("missingLinks").get(0).get("reason").asText()).contains("no base URL");
    }

    @Test
    void shouldInvestigateASingleSystemAndRejectOneOutsideTheWorkflow() throws Exception {
        JsonNode result = call(new InvestigationRequest("x", null, db, prod, FROM, TO));
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(result.get("links")).hasSize(1);
        long other = system(productId, "Other", SystemType.CACHE, splunk, prod);
        postJson(url, new InvestigationRequest("x", workflowId, other, prod, FROM, TO))
                .andExpect(status().isBadRequest());
        JsonNode inWorkflow = call(new InvestigationRequest("x", workflowId, db, prod, FROM, TO));
        assertThat(inWorkflow.get("links")).hasSize(1);
    }

    @Test
    void shouldReturnSingleAggregatedLinkForIdentifierOnly() throws Exception {
        JsonNode result = call(new InvestigationRequest("ord 1", null, null, prod, FROM, TO));
        assertThat(result.get("mode").asText()).isEqualTo("B");
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("aggregatedLink").get("toolName").asText()).isEqualTo("Splunk");
        assertThat(result.get("aggregatedLink").get("url").asText()).contains("correlationId%3D%22ord%201%22");
    }

    @Test
    void shouldPreferThePrimaryToolForTheAggregatedLink() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, datadog))
                .andExpect(status().isOk());
        JsonNode result = call(new InvestigationRequest("abc", null, null, prod, FROM, TO));
        assertThat(result.get("aggregatedLink").get("toolName").asText()).isEqualTo("Datadog");
        assertThat(result.get("aggregatedLink").get("loginUrl").asText()).isEqualTo("https://app.datadoghq.com");
    }

    @Test
    void shouldSearchAllIndexesInTheAggregatedSplunkLink() throws Exception {
        JsonNode result = call(new InvestigationRequest("abc", null, null, prod, FROM, TO));
        assertThat(result.get("aggregatedLink").get("url").asText()).contains("index%3D*");
    }

    @Test
    void shouldFailModeBWhenNoToolIsConfiguredForTheEnvironment() throws Exception {
        postJson(url, new InvestigationRequest("abc", null, null, staging, FROM, TO))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("No tool is configured")));
    }

    @Test
    void shouldReturnWorkflowHealthTableForModeC() throws Exception {
        dashboardLink(productId, api, prod, workflowId, "Latency", "https://grafana.example.com/d/lat");
        dashboardLink(productId, api, prod, null, "Generic", "https://grafana.example.com/d/gen");
        long wf2 = workflowId(productId, workflow("Other Flow", db, List.of(db), List.of()));
        dashboardLink(productId, db, prod, wf2, "Other flow board", "https://grafana.example.com/d/other");
        JsonNode result = call(new InvestigationRequest(null, workflowId, null, prod, null, null));
        assertThat(result.get("mode").asText()).isEqualTo("C");
        JsonNode rows = result.get("healthRows");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("systemName").asText()).isEqualTo("Payment API");
        assertThat(rows.get(0).get("dashboardUrl").asText()).isEqualTo("https://grafana.example.com/d/lat");
        assertThat(rows.get(0).get("hasDashboard").asBoolean()).isTrue();
        assertThat(rows.get(0).get("loginUrl").asText()).isEqualTo("https://splunk.example.com/");
        assertThat(rows.get(1).get("hasDashboard").asBoolean()).isTrue();
        assertThat(rows.get(1).get("dashboardUrl").asText()).isEqualTo("https://grafana.example.com/d/other");
        assertThat(rows.get(2).get("hasDashboard").asBoolean()).isFalse();
        assertThat(rows.get(2).has("dashboardUrl")).isFalse();
        assertThat(result.get("dashboardLinks")).hasSize(1);
        assertThat(result.get("dashboardLinks").get(0).get("name").asText()).isEqualTo("Latency");
    }

    @Test
    void shouldOnlyUseDashboardLinksOfTheSelectedEnvironmentInModeC() throws Exception {
        dashboardLink(productId, api, staging, null, "Staging only", "https://grafana.example.com/d/stg");
        JsonNode result = call(new InvestigationRequest(null, workflowId, null, prod, null, null));
        assertThat(result.get("healthRows").get(0).get("hasDashboard").asBoolean()).isFalse();
        JsonNode staged = call(new InvestigationRequest(null, null, api, staging, null, null));
        assertThat(staged.get("healthRows")).hasSize(1);
        assertThat(staged.get("healthRows").get(0).get("hasDashboard").asBoolean()).isTrue();
    }

    @Test
    void shouldIncludeTaggedDashboardsAlongsideModeAResults() throws Exception {
        dashboardLink(productId, api, prod, workflowId, "Latency", "https://grafana.example.com/d/lat");
        JsonNode result = call(new InvestigationRequest("abc", workflowId, null, prod, FROM, TO));
        assertThat(result.get("dashboardLinks")).hasSize(1);
    }

    @Test
    void shouldUseAToolSpecificSearchTemplateAndCustomVariables() throws Exception {
        long custom = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Homegrown",
                ToolCategory.LOGGING, ToolVendor.CUSTOM, null,
                "{{base_url}}/find?{{identifier_field}}={{correlation_id}}&team={{team}}&e={{environment}}",
                Map.of("team", "payments"), List.of(new ToolEnvironmentDto(prod, "https://logs.example.com"))));
        long sys = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Custom Sys", null,
                SystemType.CACHE, null, null, null, custom, null, "reqId", null, null, null, null, null,
                Set.of(prod)));
        JsonNode result = call(new InvestigationRequest("a/b", null, sys, prod, FROM, TO));
        assertThat(result.get("links").get(0).get("url").asText())
                .isEqualTo("https://logs.example.com/find?reqId=a%2Fb&team=payments&e=production");
    }

    @Test
    void shouldReportCustomToolWithoutTemplateAsMissing() throws Exception {
        long custom = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Bare",
                ToolCategory.APM, ToolVendor.CUSTOM, null, null, null,
                List.of(new ToolEnvironmentDto(prod, "https://bare.example.com"))));
        long sys = system(productId, "Bare Sys", SystemType.CACHE, custom, prod);
        JsonNode result = call(new InvestigationRequest("x", null, sys, prod, FROM, TO));
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("no search URL template");
    }

    @Test
    void shouldFlagUnresolvedVariablesInTheLink() throws Exception {
        long grafana = tool(productId, "Grafana", ToolVendor.GRAFANA, prod, "https://grafana.example.com");
        long sys = system(productId, "Graf Sys", SystemType.CACHE, grafana, prod);
        JsonNode result = call(new InvestigationRequest("x", null, sys, prod, FROM, TO));
        assertThat(result.get("links").get(0).get("unresolvedVariables").get(0).asText()).isEqualTo("datasource");
    }

    @Test
    void shouldSearchTheSystemIdentifierFieldAndFallBackToCorrelationId() throws Exception {
        JsonNode custom = call(new InvestigationRequest("x", null, api, prod, FROM, TO));
        assertThat(custom.get("links").get(0).get("url").asText()).contains("orderId%3D%22x%22");
        JsonNode fallback = call(new InvestigationRequest("x", null, db, prod, FROM, TO));
        assertThat(fallback.get("links").get(0).get("url").asText()).contains("correlationId%3Ax");
    }

    @Test
    void shouldValidateTheRequest() throws Exception {
        postJson(url, new InvestigationRequest(" ", null, null, prod, null, null)).andExpect(status().isBadRequest());
        postJson(url, new InvestigationRequest("abc", null, null, null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details[0].field", is("environmentId")));
        postJson(url, new InvestigationRequest("abc", null, null, prod, TO, FROM)).andExpect(status().isBadRequest());
        postJson(url, new InvestigationRequest("abc", 999L, null, prod, FROM, TO)).andExpect(status().isNotFound());
        postJson(url, new InvestigationRequest("abc", null, 999L, prod, FROM, TO)).andExpect(status().isNotFound());
        long other = product("Other");
        long foreignEnv = environment(other, "production");
        postJson(url, new InvestigationRequest("abc", null, null, foreignEnv, FROM, TO))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldDefaultTheTimeRangeToTheLastHour() throws Exception {
        JsonNode result = call(new InvestigationRequest("abc", workflowId, null, prod, null, null));
        Instant from = Instant.parse(result.get("timeFrom").asText());
        Instant to = Instant.parse(result.get("timeTo").asText());
        assertThat(java.time.Duration.between(from, to)).isEqualTo(java.time.Duration.ofHours(1));
    }

    @Test
    void shouldRespondWithinTwoSecondsForALargeWorkflow() throws Exception {
        java.util.List<Long> ids = new java.util.ArrayList<>(List.of(api));
        for (int i = 0; i < 30; i++) {
            ids.add(system(productId, "Bulk " + i, SystemType.MICROSERVICE, splunk, prod));
        }
        long big = workflowId(productId, workflow("Big", api, ids, List.of()));
        long start = System.nanoTime();
        JsonNode result = call(new InvestigationRequest("abc", big, null, prod, FROM, TO));
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(result.get("links")).hasSize(31);
        assertThat(millis).isLessThan(2000);
        postJson(url, new InvestigationRequest("abc", big, null, prod, FROM, TO))
                .andExpect(jsonPath("$.links[0].url", startsWith("https://")))
                .andExpect(jsonPath("$.links", hasSize(31)));
    }
}
