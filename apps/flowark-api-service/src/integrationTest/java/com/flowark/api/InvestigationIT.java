package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
    private long aks;
    private long dataHost;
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
        splunk = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com/");
        // an APM entry that is also used as a log search (its links say so explicitly)
        datadog = tool(productId, "Datadog", ToolCategory.APM, "datadog", prod, "https://app.datadoghq.com",
                com.flowark.model.enums.LinkKind.LOG_SEARCH);
        aks = platform(productId, "AKS", prod, staging);
        dataHost = platform(productId, "Data host", prod);
        api = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null, aks,
                "application", List.of(toolEntry(splunk)), null, Map.of("logIndex", "payments",
                "identifierField", "orderId")));
        db = system(productId, "Payments DB", "database", datadog, dataHost);
        lambda = system(productId, "Fraud Lambda", "application", null, dataHost);
        workflowId = workflowId(productId, workflow("Create Payment", api, List.of(api, db, lambda),
                List.of(connection(api, db, true), connection(db, lambda, true))));
        url = "/api/v1/products/" + productId + "/investigations";
    }

    private JsonNode call(InvestigationRequest request) throws Exception {
        return json(postJson(url, request).andExpect(status().isOk()));
    }

    private InvestigationRequest request(String identifier, Long workflow, Long system, Long environment) {
        return new InvestigationRequest(identifier, workflow, system, environment, null, null, FROM, TO);
    }

    private void clearDefaultTool() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, null, null, null, null,
                null)).andExpect(status().isOk());
    }

    @Test
    void shouldReturnLinkPerSystemInScopeWithIdentifierTimeRangeAndLoginUrl() throws Exception {
        JsonNode result = call(request("ord-2026-7f3a", workflowId, null, prod));
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(result.get("links")).hasSize(3);
        JsonNode first = result.get("links").get(0);
        assertThat(first.get("systemName").asText()).isEqualTo("Payment API");
        assertThat(first.get("systemType").asText()).isEqualTo("application");
        assertThat(first.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(first.get("toolCategory").asText()).isEqualTo("logging");
        assertThat(first.get("loginUrl").asText()).isEqualTo("https://splunk.example.com/");
        assertThat(first.get("url").asText())
                .startsWith("https://splunk.example.com/en-US/app/search/search?q=search%20index%3D%22payments%22%20")
                .contains("orderId%3D%22ord-2026-7f3a%22")
                .contains("earliest=2026-10-28T10%3A00%3A00Z")
                .contains("latest=2026-10-28T11%3A00%3A00Z");
        assertThat(first.get("unresolvedVariables")).isEmpty();
        JsonNode second = result.get("links").get(1);
        assertThat(second.get("url").asText()).startsWith("https://app.datadoghq.com/logs?query=%40correlationId%3A%22"
                + "ord-2026-7f3a%22&from_ts=" + FROM.toEpochMilli());
    }

    @Test
    void shouldFallBackToTheProductDefaultToolWhenASystemNamesNone() throws Exception {
        JsonNode result = call(request("x", workflowId, null, prod));
        JsonNode fraud = result.get("links").get(2);
        assertThat(fraud.get("systemName").asText()).isEqualTo("Fraud Lambda");
        assertThat(fraud.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(result.get("missingLinks")).isEmpty();
    }

    @Test
    void shouldReportSystemsWithoutAnyToolInMissingLinks() throws Exception {
        clearDefaultTool();
        JsonNode result = call(request("x", workflowId, null, prod));
        assertThat(result.get("links")).hasSize(2);
        assertThat(result.get("missingLinks")).hasSize(1);
        assertThat(result.get("missingLinks").get(0).get("systemName").asText()).isEqualTo("Fraud Lambda");
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("No tool configured");
    }

    @Test
    void shouldCoverASystemWithEveryToolNamedByItsPlatform() throws Exception {
        long both = platform(productId, "Both tools", prod);
        putJson("/api/v1/products/" + productId + "/platforms/" + both, new com.flowark.model.platform.PlatformRequest(
                "Both tools", null, com.flowark.model.enums.DeploymentModel.OTHER, null, null, null,
                java.util.Set.of(prod), List.of(toolEntry(splunk), toolEntry(datadog)), null, null))
                .andExpect(status().isOk());
        long sys = system(productId, "Two Tools", "application", null, both);
        JsonNode result = call(request("x", null, sys, prod));
        assertThat(result.get("links")).hasSize(2);
        assertThat(result.get("links").get(0).get("toolName").asText()).isEqualTo("Splunk");
        assertThat(result.get("links").get(1).get("toolName").asText()).isEqualTo("Datadog");
    }

    @Test
    void shouldReportSystemsThatDoNotRunInTheEnvironmentOrToolsWithoutBaseUrl() throws Exception {
        JsonNode result = call(request("x", workflowId, null, staging));
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("missingLinks")).hasSize(3);
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("staging");
        assertThat(result.get("missingLinks").get(1).get("reason").asText()).contains("does not run in environment");

        long stagingTool = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Kibana",
                ToolCategory.LOGGING, "elk", null, null, null, null, null, List.of(), null));
        long noBase = system(productId, "No Base", "other", stagingTool, dataHost);
        JsonNode single = call(request("x", null, noBase, prod));
        assertThat(single.get("missingLinks").get(0).get("reason").asText()).contains("no base URL");
    }

    @Test
    void shouldInvestigateASingleSystemAndRejectOneOutsideTheWorkflow() throws Exception {
        JsonNode result = call(request("x", null, db, prod));
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(result.get("links")).hasSize(1);
        long other = system(productId, "Other", "other", splunk, dataHost);
        postJson(url, request("x", workflowId, other, prod)).andExpect(status().isBadRequest());
        JsonNode inWorkflow = call(request("x", workflowId, db, prod));
        assertThat(inWorkflow.get("links")).hasSize(1);
    }

    @Test
    void shouldReturnSingleAggregatedLinkForIdentifierOnly() throws Exception {
        JsonNode result = call(request("ord 1", null, null, prod));
        assertThat(result.get("mode").asText()).isEqualTo("B");
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("aggregatedLink").get("toolName").asText()).isEqualTo("Splunk");
        assertThat(result.get("aggregatedLink").get("url").asText()).contains("correlationId%3D%22ord%201%22");
    }

    @Test
    void shouldPreferTheDefaultToolForTheAggregatedLink() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, datadog, null, null, null,
                null)).andExpect(status().isOk());
        JsonNode result = call(request("abc", null, null, prod));
        assertThat(result.get("aggregatedLink").get("toolName").asText()).isEqualTo("Datadog");
        assertThat(result.get("aggregatedLink").get("loginUrl").asText()).isEqualTo("https://app.datadoghq.com");
    }

    @Test
    void shouldSearchTheIndexesKeptOnSystemsTogetherInTheAggregatedLink() throws Exception {
        JsonNode result = call(request("abc", null, null, prod));
        assertThat(result.get("aggregatedLink").get("url").asText()).contains("index%3D%22payments%22")
                .contains("correlationId%3D%22abc%22");
    }

    @Test
    void shouldFailModeBWhenNoToolIsConfiguredForTheEnvironment() throws Exception {
        postJson(url, request("abc", null, null, staging))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("No tool is configured")));
    }

    private void setDashboards(long systemId, long platformId, Dashboard... dashboards) throws Exception {
        putJson("/api/v1/products/" + productId + "/systems/" + systemId, new SystemRequest(
                api == systemId ? "Payment API" : "Payments DB", null, platformId, api == systemId
                        ? "application" : "database", api == systemId ? List.of(toolEntry(splunk))
                        : List.of(toolEntry(datadog)), List.of(dashboards), null)).andExpect(status().isOk());
    }

    private Dashboard dashboard(String name, String address, Long environmentId, String workflow) {
        return new Dashboard(name, address, null, null, null, environmentId, null, null, workflow);
    }

    @Test
    void shouldReturnWorkflowHealthTableForModeC() throws Exception {
        setDashboards(api, aks, dashboard("Latency", "https://grafana.example.com/d/lat", prod, "Create Payment"),
                dashboard("Generic", "https://grafana.example.com/d/gen", prod, null));
        long wf2 = workflowId(productId, workflow("Other Flow", db, List.of(db), List.of()));
        setDashboards(db, dataHost, dashboard("Other flow board", "https://grafana.example.com/d/other", prod,
                "Other Flow"));
        JsonNode result = call(new InvestigationRequest(null, workflowId, null, prod, null, null, null, null));
        assertThat(result.get("mode").asText()).isEqualTo("C");
        JsonNode rows = result.get("healthRows");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("systemName").asText()).isEqualTo("Payment API");
        assertThat(rows.get(0).get("platformName").asText()).isEqualTo("AKS");
        assertThat(rows.get(0).get("dashboardUrl").asText()).isEqualTo("https://grafana.example.com/d/lat");
        assertThat(rows.get(0).get("hasDashboard").asBoolean()).isTrue();
        assertThat(rows.get(0).get("loginUrl").asText()).isEqualTo("https://splunk.example.com/");
        assertThat(rows.get(1).get("hasDashboard").asBoolean()).isFalse();
        assertThat(rows.get(2).get("hasDashboard").asBoolean()).isFalse();
        assertThat(rows.get(2).has("dashboardUrl")).isFalse();
        assertThat(result.get("dashboards")).hasSize(2);
        assertThat(result.get("dashboards").get(0).get("name").asText()).isEqualTo("Latency");
        assertThat(result.get("dashboards").get(0).get("ownerType").asText()).isEqualTo("system");
        JsonNode other = call(new InvestigationRequest(null, wf2, null, prod, null, null, null, null));
        assertThat(other.get("healthRows").get(0).get("dashboardUrl").asText())
                .isEqualTo("https://grafana.example.com/d/other");
    }

    @Test
    void shouldOnlyUseDashboardsOfTheSelectedEnvironmentInModeC() throws Exception {
        setDashboards(api, aks, dashboard("Staging only", "https://grafana.example.com/d/stg", staging, null));
        JsonNode result = call(new InvestigationRequest(null, workflowId, null, prod, null, null, null, null));
        assertThat(result.get("healthRows").get(0).get("hasDashboard").asBoolean()).isFalse();
        JsonNode staged = call(new InvestigationRequest(null, null, api, staging, null, null, null, null));
        assertThat(staged.get("healthRows")).hasSize(1);
        assertThat(staged.get("healthRows").get(0).get("hasDashboard").asBoolean()).isTrue();
    }

    @Test
    void shouldIncludeWorkflowTaggedDashboardsAlongsideModeAResults() throws Exception {
        setDashboards(api, aks, dashboard("Latency", "https://grafana.example.com/d/lat", prod, "Create Payment"),
                dashboard("Elsewhere", "https://grafana.example.com/d/else", prod, "Another Workflow"));
        JsonNode result = call(request("abc", workflowId, null, prod));
        assertThat(result.get("dashboards")).hasSize(1);
        assertThat(result.get("dashboards").get(0).get("name").asText()).isEqualTo("Latency");
    }

    @Test
    void shouldUseAToolSpecificSearchTemplateAndCustomVariables() throws Exception {
        long custom = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Homegrown",
                ToolCategory.LOGGING, "custom", null,
                "{{base_url}}/find?{{identifier_field}}={{correlation_id}}&team={{team}}&e={{environment}}",
                Map.of("team", "payments"), null, null, List.of(new ToolEnvironmentDto(prod, "https://logs.example.com")), null));
        long sys = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Custom Sys", null,
                dataHost, "other", List.of(toolEntry(custom)), null, Map.of("identifierField", "reqId")));
        JsonNode result = call(request("a/b", null, sys, prod));
        assertThat(result.get("links").get(0).get("url").asText())
                .isEqualTo("https://logs.example.com/find?reqId=a%2Fb&team=payments&e=production");
    }

    @Test
    void shouldUseTheToolDefaultBaseUrlForEnvironmentsWithoutTheirOwn() throws Exception {
        long splunk = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Splunk Default",
                ToolCategory.LOGGING, "splunk", null, null, null, null, null, List.of(), "https://default.example.com"));
        long sys = system(productId, "Default Url Sys", "other", splunk, dataHost);
        JsonNode result = call(request("x", null, sys, prod));
        assertThat(result.get("links")).hasSize(1);
        assertThat(result.get("links").get(0).get("url").asText()).startsWith("https://default.example.com/");
    }

    @Test
    void shouldOpenTheToolAddressWithTheQueryToCopyWhenTheVendorHasNoDialect() throws Exception {
        long custom = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Bare",
                ToolCategory.LOGGING, "custom", null, null, null, null, null,
                List.of(new ToolEnvironmentDto(prod, "https://bare.example.com")), null));
        long sys = system(productId, "Bare Sys", "other", custom, dataHost);
        JsonNode link = call(request("x", null, sys, prod)).get("links").get(0);
        assertThat(link.get("url").asText()).isEqualTo("https://bare.example.com");
        assertThat(link.get("query").asText()).isEqualTo("correlationId=\"x\"");
        assertThat(link.get("kind").asText()).isEqualTo("log_search");
    }

    @Test
    void shouldReportAVendorThatDoesNotOfferTheRequestedKind() throws Exception {
        long splunkHealth = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Splunk Health",
                ToolCategory.APM, "splunk", null, null, null, null, null,
                List.of(new ToolEnvironmentDto(prod, "https://splunk.example.com")), null,
                List.of(com.flowark.model.enums.LinkKind.SERVICE)));
        long sys = system(productId, "Health Sys", "other", splunkHealth, dataHost);
        JsonNode missing = call(request("x", null, sys, prod)).get("missingLinks").get(0);
        assertThat(missing.get("code").asText()).isEqualTo("kind_not_supported");
        assertThat(missing.get("kind").asText()).isEqualTo("service");
        assertThat(missing.get("toolName").asText()).isEqualTo("Splunk Health");
    }

    @Test
    void shouldFlagUnresolvedVariablesInTheLink() throws Exception {
        long grafana = tool(productId, "Grafana", "grafana", prod, "https://grafana.example.com");
        long sys = system(productId, "Graf Sys", "other", grafana, dataHost);
        JsonNode result = call(request("x", null, sys, prod));
        assertThat(result.get("links").get(0).get("unresolvedVariables").get(0).asText()).isEqualTo("datasource");
    }

    @Test
    void shouldSearchTheSystemIdentifierFieldAndFallBackToCorrelationId() throws Exception {
        JsonNode custom = call(request("x", null, api, prod));
        assertThat(custom.get("links").get(0).get("url").asText()).contains("orderId%3D%22x%22");
        JsonNode fallback = call(request("x", null, db, prod));
        assertThat(fallback.get("links").get(0).get("url").asText()).contains("correlationId%3A%22x%22");
    }

    @Test
    void shouldValidateTheRequest() throws Exception {
        postJson(url, request(" ", null, null, prod)).andExpect(status().isBadRequest());
        postJson(url, request("abc", null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details[0].field", is("environmentId")));
        postJson(url, new InvestigationRequest("abc", null, null, prod, null, null, TO, FROM))
                .andExpect(status().isBadRequest());
        postJson(url, request("abc", 999L, null, prod)).andExpect(status().isNotFound());
        postJson(url, request("abc", null, 999L, prod)).andExpect(status().isNotFound());
        long other = product("Other");
        long foreignEnv = environment(other, "production");
        postJson(url, request("abc", null, null, foreignEnv)).andExpect(status().isNotFound());
    }

    @Test
    void shouldDefaultTheTimeRangeToTheLastHour() throws Exception {
        JsonNode result = call(new InvestigationRequest("abc", workflowId, null, prod, null, null, null, null));
        Instant from = Instant.parse(result.get("timeFrom").asText());
        Instant to = Instant.parse(result.get("timeTo").asText());
        assertThat(java.time.Duration.between(from, to)).isEqualTo(java.time.Duration.ofHours(1));
    }

    @Test
    void shouldRespondWithinTwoSecondsForALargeWorkflow() throws Exception {
        java.util.List<Long> ids = new java.util.ArrayList<>(List.of(api));
        for (int i = 0; i < 30; i++) {
            ids.add(system(productId, "Bulk " + i, "application", splunk, aks));
        }
        long big = workflowId(productId, workflow("Big", api, ids, List.of()));
        long start = System.nanoTime();
        JsonNode result = call(request("abc", big, null, prod));
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(result.get("links")).hasSize(31);
        assertThat(millis).isLessThan(2000);
        postJson(url, request("abc", big, null, prod))
                .andExpect(jsonPath("$.links[0].url", startsWith("https://")))
                .andExpect(jsonPath("$.links", hasSize(31)));
    }

    @Test
    void shouldNameTheToolAnEntryWithoutFieldsBindsEvenWithAnExplicitType() throws Exception {
        long sys = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Typed", null, dataHost,
                "application", List.of(new AttributeEntry(ToolCategory.LOGGING, splunk, null, List.of())), null, null));
        JsonNode result = call(request("x", null, sys, prod));
        assertThat(result.get("links")).hasSize(1);
        assertThat(result.get("links").get(0).get("toolName").asText()).isEqualTo("Splunk");
    }
}
