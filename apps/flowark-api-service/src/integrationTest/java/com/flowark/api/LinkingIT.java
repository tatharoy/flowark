package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import com.flowark.model.workflow.ConnectionRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The linking scenarios of docs/decisions.md (LE-xx): what an investigation returns for each kind of request, for systems
 * that are not deployed, tools that do not apply, and the new link kinds.
 */
class LinkingIT extends AbstractApiIT {

    private static final Instant FROM = Instant.parse("2026-11-09T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-09T11:00:00Z");

    private long productId;
    private long dev;
    private long prod;
    private long splunk;
    private long apm;
    private long grafana;
    private long aks;
    private long greenfield;
    private long api;
    private long svc;
    private long db;
    private long fresh;
    private long ext;
    private long workflowId;
    private String url;

    private static AttributeField field(String name, String value, AttributeRole role) {
        return new AttributeField(null, null, null, name, value, role);
    }

    private AttributeEntry entry(Long toolId, ToolCategory type, AttributeField... fields) {
        return new AttributeEntry(type, toolId, null, List.of(fields));
    }

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Linking");
        dev = environment(productId, "dev");
        prod = environment(productId, "production");
        splunk = tool(productId, "Splunk", ToolCategory.LOGGING, "splunk", prod, "https://splunk.example.com");
        apm = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Dynatrace APM", ToolCategory.APM,
                "dynatrace", null, null, null, null, null, List.of(new ToolEnvironmentDto(prod, "https://dt.example.com")),
                null, List.of(LinkKind.SERVICE, LinkKind.TRACE, LinkKind.PROBLEMS)));
        grafana = tool(productId, "Grafana", ToolCategory.METRICS, "grafana", prod, "https://grafana.example.com");
        aks = platform(productId, "AKS", dev, prod);
        greenfield = platform(productId, "Greenfield", dev);
        // product layer: the identifier field and the index for every logging tool
        putJson("/api/v1/products/" + productId, new ProductRequest("Linking", null, null, splunk, null,
                List.of(entry(null, ToolCategory.LOGGING, field("correlationId", "{identifier}",
                        AttributeRole.CORRELATION_ID), field("index", "payments", AttributeRole.INDEX))), null, null))
                .andExpect(status().isOk());
        api = systemWith("Payment API", "application", aks, List.of(
                entry(splunk, null, field("app", "payment-api", null)),
                entry(apm, null, field("service", "PaymentApi", AttributeRole.SERVICE))), null, null);
        svc = systemWith("Payment Service", "application", aks, List.of(
                entry(splunk, null, field("app", "payment-service", null)),
                entry(apm, null, field("service", "PaymentService", AttributeRole.SERVICE))), null, null);
        db = systemWith("Payments DB", "database", aks, List.of(
                entry(apm, null, field("service", "payments-db", AttributeRole.SERVICE))), List.of(splunk), null);
        fresh = systemWith("Fraud Check", "application", aks, List.of(
                entry(splunk, null, field("app", "fraud-check", null))), null, List.of(dev));
        ext = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Card Network", null, aks,
                "application", List.of(), null, Map.of("boundary", "external")));
        workflowId = workflowId(productId, workflow("Settle Payment", api, List.of(api, svc, fresh, db, ext), List.of(
                connection(api, svc, true),
                new ConnectionRequest(api, fresh, Protocol.HTTP, null, "fraud", null, null, null, null, List.of(dev)),
                new ConnectionRequest(svc, db, Protocol.DATABASE_WRITE, ConnectionMode.SYNC, "payments", null, null, null,
                        null),
                connection(svc, ext, false))));
        url = "/api/v1/products/" + productId + "/investigations";
    }

    private long systemWith(String name, String type, long platformId, List<AttributeEntry> attributes,
                            List<Long> excludedTools, List<Long> environments) throws Exception {
        return createdId("/api/v1/products/" + productId + "/systems", new SystemRequest(name, null, platformId, type,
                attributes, null, null, environments, excludedTools));
    }

    private JsonNode call(String identifier, Long workflow, Long system, Long environment) throws Exception {
        return call(new InvestigationRequest(identifier, workflow, system, environment, null, null, FROM, TO));
    }

    private JsonNode call(InvestigationRequest request) throws Exception {
        return json(postJson(url, request).andExpect(status().isOk()));
    }

    private InvestigationRequest with(String identifier, Long workflow, Long system, Long environment,
                                      AttributeRole role, Boolean errorsOnly, Boolean showUndeployed) {
        return new InvestigationRequest(identifier, workflow, system, environment, null, null, FROM, TO, role, errorsOnly,
                showUndeployed);
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> out = new ArrayList<>();
        array.forEach(out::add);
        return out;
    }

    private static List<JsonNode> linksOf(JsonNode result, String system, String kind) {
        return list(result.get("links")).stream().filter(l -> system.equals(l.get("systemName").asText())
                && kind.equals(l.get("kind").asText())).toList();
    }

    private static JsonNode row(JsonNode result, String system) {
        return list(result.get("systems")).stream().filter(r -> system.equals(r.get("systemName").asText())).findFirst()
                .orElseThrow();
    }

    private static List<JsonNode> wide(JsonNode result, String kind) {
        return list(result.get("workflowLinks")).stream().filter(l -> kind.equals(l.get("kind").asText())).toList();
    }

    // ---------------------------------------------------------------------------------------------- requests (LE-01..07)

    @Test
    void shouldRejectARequestWithNothingButTheEnvironment() throws Exception {
        postJson(url, new InvestigationRequest(null, null, null, prod, null, null, FROM, TO))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturnRowsInFlowOrderWithLogsHealthAndTraceForWorkflowAndIdentifier() throws Exception {
        JsonNode result = call("corr-1", workflowId, null, prod);
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(list(result.get("systems"))).extracting(r -> r.get("systemName").asText())
                .containsExactly("Payment API", "Payment Service", "Fraud Check", "Payments DB", "Card Network");
        JsonNode logs = linksOf(result, "Payment API", "log_search").get(0);
        assertThat(logs.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(logs.get("query").asText()).contains("index=\"payments\"").contains("app=\"payment-api\"")
                .endsWith("correlationId=\"corr-1\"");
        assertThat(linksOf(result, "Payment API", "service")).hasSize(1);
        assertThat(linksOf(result, "Payment API", "service").get(0).get("url").asText())
                .startsWith("https://dt.example.com/ui/apps/dynatrace.services/explorer/services?perspective=performance&tf=")
                .endsWith("#filtering=dt.service.name%20%3D%20%22PaymentApi%22");
        assertThat(linksOf(result, "Payment API", "trace")).hasSize(1);
        assertThat(linksOf(result, "Payment API", "problems")).hasSize(1);
    }

    @Test
    void shouldSearchTracesByTheResolvedCorrelationIdWhileLogsKeepTheTypedIdentifier() throws Exception {
        JsonNode result = call(new InvestigationRequest("ORD-1", workflowId, null, prod, null, null, FROM, TO, null, null,
                null, true, "corr-9"));
        assertThat(wide(result, "trace").get(0).get("query").asText()).isEqualTo("correlationId = \"corr-9\"");
        JsonNode logs = linksOf(result, "Payment API", "log_search").get(0);
        assertThat(logs.get("query").asText()).contains("ORD-1").doesNotContain("corr-9");
        JsonNode without = call(new InvestigationRequest("ORD-1", workflowId, null, prod, null, null, FROM, TO, null, null,
                null, true, null));
        assertThat(wide(without, "trace").get(0).get("query").asText()).isEqualTo("correlationId = \"ORD-1\"");
    }

    @Test
    void shouldAddWorkflowWideLinksForAWorkflowRequest() throws Exception {
        JsonNode result = call("corr-1", workflowId, null, prod);
        JsonNode logs = wide(result, "log_search").get(0);
        assertThat(logs.get("query").asText()).startsWith("search index=\"payments\" ")
                .contains("(app=\"payment-api\" OR app=\"payment-service\")").endsWith("correlationId=\"corr-1\"");
        assertThat(logs.get("systemIds")).hasSize(2);
        JsonNode trace = wide(result, "trace").get(0);
        assertThat(trace.get("url").asText()).startsWith("https://dt.example.com/ui/apps/dynatrace.distributedtracing");
        assertThat(trace.get("query").asText()).isEqualTo("correlationId = \"corr-1\"");
        JsonNode problems = wide(result, "problems").get(0);
        assertThat(problems.get("services")).extracting(JsonNode::asText).containsExactly("PaymentApi", "PaymentService",
                "payments-db");
    }

    @Test
    void shouldWriteLokiQueriesFromTheServiceOfEachSystemAndOfTheWholeWorkflow() throws Exception {
        long loki = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Loki", ToolCategory.LOGGING,
                "grafana-loki", null, null, Map.of("datasource", "loki", "label", "service"), null, null,
                List.of(new ToolEnvironmentDto(prod, "https://grafana.example.com")), null, null));
        long first = systemWith("Loki Gateway", "application", aks, List.of(
                entry(loki, null, field("service", "order-gateway", AttributeRole.SERVICE))), null, null);
        long second = systemWith("Loki Products", "application", aks, List.of(
                entry(loki, null, field("service", "product-api", AttributeRole.SERVICE))), null, null);
        long lokiWorkflow = workflowId(productId, workflow("Loki Flow", first, List.of(first, second),
                List.of(connection(first, second, true))));

        JsonNode result = call("corr-1", lokiWorkflow, null, prod);

        JsonNode own = linksOf(result, "Loki Gateway", "log_search").get(0);
        assertThat(own.get("query").asText()).isEqualTo("{service=~\"order-gateway\"} |= \"corr-1\"");
        assertThat(own.get("url").asText()).startsWith("https://grafana.example.com/explore?schemaVersion=1&panes=")
                .contains("%22datasource%22%3A%22loki%22");
        JsonNode all = wide(result, "log_search").get(0);
        assertThat(all.get("query").asText()).isEqualTo("{service=~\"order-gateway|product-api\"} |= \"corr-1\"");
    }

    @Test
    void shouldFillTheToolVariablesInWorkflowWideAndIdentifierOnlyTraceLinks() throws Exception {
        long tempo = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Tempo", ToolCategory.TRACING,
                "tempo", null, null, Map.of("datasource", "tempo"), null, null,
                List.of(new ToolEnvironmentDto(prod, "https://grafana.example.com")), null, null));
        long traced = systemWith("Traced API", "application", aks, List.of(
                entry(tempo, null, field("service.name", "traced-api", AttributeRole.SERVICE))), null, null);
        long tracedWorkflow = workflowId(productId, workflow("Traced Flow", traced, List.of(traced), List.of()));

        JsonNode workflowWide = wide(call("corr-1", tracedWorkflow, null, prod), "trace").stream()
                .filter(l -> "Tempo".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(workflowWide.get("url").asText()).contains("%22datasource%22%3A%22tempo%22").doesNotContain("{{");
        assertThat(workflowWide.get("query").asText()).isEqualTo("{ span.correlationId = \"corr-1\" }");

        JsonNode identifierOnly = wide(call("corr-1", null, null, prod), "trace").stream()
                .filter(l -> "Tempo".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(identifierOnly.get("url").asText()).contains("%22datasource%22%3A%22tempo%22").doesNotContain("{{");
    }

    @Test
    void shouldUseTheIdentifierFieldOfTheToolInWorkflowWideAndIdentifierOnlyTraceLinks() throws Exception {
        long apmTool = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Elastic APM", ToolCategory.APM,
                "elastic", null, null, null,
                List.of(entry(null, null, field("labels.correlationId", "{identifier}", AttributeRole.CORRELATION_ID),
                        field("labels.objectId", "{identifier}", AttributeRole.OBJECT_ID))), null,
                List.of(new ToolEnvironmentDto(prod, "https://kibana.example.com")), null, List.of(LinkKind.TRACE)));
        long traced = systemWith("Apm API", "application", aks, List.of(
                entry(apmTool, null, field("service.name", "apm-api", AttributeRole.SERVICE))), null, null);
        long tracedWorkflow = workflowId(productId, workflow("Apm Flow", traced, List.of(traced), List.of()));

        JsonNode workflowWide = wide(call("corr-1", tracedWorkflow, null, prod), "trace").stream()
                .filter(l -> "Elastic APM".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(workflowWide.get("query").asText()).isEqualTo("labels.correlationId:\"corr-1\"");

        JsonNode identifierOnly = wide(call("corr-1", null, null, prod), "trace").stream()
                .filter(l -> "Elastic APM".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(identifierOnly.get("query").asText()).isEqualTo("labels.correlationId:\"corr-1\"");

        JsonNode byObject = wide(json(postJson(url, with("RFD-1", tracedWorkflow, null, prod, AttributeRole.OBJECT_ID, null,
                null)).andExpect(status().isOk())), "trace").stream()
                .filter(l -> "Elastic APM".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(byObject.get("query").asText()).isEqualTo("labels.objectId:\"RFD-1\"");
    }

    @Test
    void shouldSearchTheFirstServiceOfTheWorkflowInAWorkflowWideJaegerTraceLink() throws Exception {
        long jaeger = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Jaeger", ToolCategory.TRACING,
                "jaeger", null, null, null, null, null,
                List.of(new ToolEnvironmentDto(prod, "https://jaeger.example.com")), null, null));
        long first = systemWith("Jaeger Gateway", "application", aks, List.of(
                entry(jaeger, null, field("service.name", "order-gateway", AttributeRole.SERVICE))), null, null);
        long second = systemWith("Jaeger Products", "application", aks, List.of(
                entry(jaeger, null, field("service.name", "product-api", AttributeRole.SERVICE))), null, null);
        long jaegerWorkflow = workflowId(productId, workflow("Jaeger Flow", first, List.of(first, second),
                List.of(connection(first, second, true))));

        JsonNode link = wide(call("corr-1", jaegerWorkflow, null, prod), "trace").stream()
                .filter(l -> "Jaeger".equals(l.get("toolName").asText())).findFirst().orElseThrow();
        assertThat(link.get("url").asText()).startsWith("https://jaeger.example.com/search?service=order-gateway&tags=");
        assertThat(link.get("query").asText()).isEqualTo("{\"correlationId\":\"corr-1\"}");

        JsonNode own = linksOf(call("corr-1", jaegerWorkflow, null, prod), "Jaeger Products", "trace").get(0);
        assertThat(own.get("url").asText()).startsWith("https://jaeger.example.com/search?service=product-api&tags=");
    }

    @Test
    void shouldGiveLogsWithoutAnIdentifierAndAskForOneWhereATraceNeedsIt() throws Exception {
        JsonNode result = call(null, workflowId, null, prod);
        assertThat(result.get("mode").asText()).isEqualTo("C");
        JsonNode logs = linksOf(result, "Payment API", "log_search").get(0);
        assertThat(logs.get("query").asText()).isEqualTo("search index=\"payments\" app=\"payment-api\"");
        assertThat(linksOf(result, "Payment API", "service")).hasSize(1);
        assertThat(linksOf(result, "Payment API", "trace")).isEmpty();
        JsonNode missing = list(result.get("missingLinks")).stream()
                .filter(m -> "trace".equals(m.path("kind").asText()) && "Payment API".equals(m.get("systemName").asText()))
                .findFirst().orElseThrow();
        assertThat(missing.get("code").asText()).isEqualTo("identifier_required");
        assertThat(wide(result, "trace").get(0).get("missing").asText()).isEqualTo("identifier_required");
        assertThat(wide(result, "trace").get(0).has("url")).isFalse();
        assertThat(result.get("healthRows")).hasSize(5);
    }

    @Test
    void shouldBuildOneRowForASystemWithAndWithoutIdentifier() throws Exception {
        JsonNode withId = call("corr-1", null, api, prod);
        assertThat(list(withId.get("systems"))).hasSize(1);
        assertThat(withId.get("workflowLinks")).isEmpty();
        assertThat(linksOf(withId, "Payment API", "trace")).hasSize(1);
        JsonNode without = call(null, null, api, prod);
        assertThat(linksOf(without, "Payment API", "log_search").get(0).get("query").asText()).doesNotContain("correlationId");
        assertThat(linksOf(without, "Payment API", "service")).hasSize(1);
        assertThat(linksOf(without, "Payment API", "problems")).hasSize(1);
    }

    @Test
    void shouldUseTheWorkflowFieldsForOneSystemInsideAWorkflow() throws Exception {
        putJson("/api/v1/products/" + productId + "/workflows/" + workflowId, new com.flowark.model.workflow.WorkflowRequest(
                "Settle Payment", null, new com.flowark.model.workflow.EntryPoint(api,
                com.flowark.model.enums.HttpMethod.POST, "/payments"), false, Set.of(), List.of(api, svc, fresh, db, ext),
                List.of(connection(api, svc, true), connection(svc, db, false), connection(svc, ext, false)),
                null, List.of(entry(null, ToolCategory.LOGGING, field("flow", "settle", null))), null, null))
                .andExpect(status().isOk());
        JsonNode result = call(null, workflowId, api, prod);
        assertThat(list(result.get("systems"))).hasSize(1);
        assertThat(linksOf(result, "Payment API", "log_search").get(0).get("query").asText()).contains("flow=\"settle\"");
        assertThat(result.get("workflowLinks")).isEmpty();
    }

    @Test
    void shouldSearchEverywhereWithTheToolsForAnIdentifierOnly() throws Exception {
        JsonNode result = call("corr-1", null, null, prod);
        assertThat(result.get("mode").asText()).isEqualTo("B");
        assertThat(result.get("systems")).isEmpty();
        JsonNode logs = result.get("aggregatedLink");
        assertThat(logs.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(logs.get("url").asText()).contains("index%3D%22payments%22").contains("correlationId%3D%22corr-1%22");
        assertThat(logs.get("filters").asText()).isEqualTo("index=\"payments\"");
        JsonNode trace = wide(result, "trace").get(0);
        assertThat(trace.get("toolName").asText()).isEqualTo("Dynatrace APM");
        assertThat(trace.get("query").asText()).isEqualTo("correlationId = \"corr-1\"");
    }

    @Test
    void shouldSearchTheIndexesOfTheSystemsTogetherWhenTheyAreNotSetForTheProduct() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Linking", null, null, splunk, null,
                List.of(entry(null, ToolCategory.LOGGING, field("correlationId", "{identifier}",
                        AttributeRole.CORRELATION_ID))), null, null)).andExpect(status().isOk());
        putJson("/api/v1/products/" + productId + "/systems/" + api, new SystemRequest("Payment API", null, aks,
                "application", List.of(entry(splunk, null, field("index", "payments", AttributeRole.INDEX))), null, null))
                .andExpect(status().isOk());
        putJson("/api/v1/products/" + productId + "/systems/" + svc, new SystemRequest("Payment Service", null, aks,
                "application", List.of(entry(splunk, null, field("index", "orders", AttributeRole.INDEX))), null, null))
                .andExpect(status().isOk());
        JsonNode link = call("corr-1", null, null, prod).get("aggregatedLink");
        String query = java.net.URLDecoder.decode(link.get("url").asText(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(query).contains("(index=\"payments\" OR index=\"orders\")").contains("correlationId=\"corr-1\"");
    }

    @Test
    void shouldSearchWithoutAnIndexWhenNoneIsSetAnywhere() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Linking", null, null, splunk, null, null, null, null))
                .andExpect(status().isOk());
        JsonNode link = call("corr-1", null, null, prod).get("aggregatedLink");
        assertThat(java.net.URLDecoder.decode(link.get("url").asText(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("search correlationId=\"corr-1\"").doesNotContain("index=");
    }

    @Test
    void shouldFailAnIdentifierOnlySearchWhenNoToolHasAnAddressInTheEnvironment() throws Exception {
        postJson(url, new InvestigationRequest("corr-1", null, null, dev, null, null, FROM, TO))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("No tool is configured")));
    }

    // ---------------------------------------------------------------------------------------------- identifiers (LE-12..14)

    @Test
    void shouldSearchTheObjectIdFieldOfTheWorkflowWhenTheRoleIsObjectId() throws Exception {
        putJson("/api/v1/products/" + productId + "/workflows/" + workflowId, new com.flowark.model.workflow.WorkflowRequest(
                "Settle Payment", null, new com.flowark.model.workflow.EntryPoint(api,
                com.flowark.model.enums.HttpMethod.POST, "/payments"), false, Set.of(), List.of(api, svc),
                List.of(connection(api, svc, true)), null, List.of(entry(null, ToolCategory.LOGGING,
                field("paymentId", "{identifier}", AttributeRole.OBJECT_ID))), null, null)).andExpect(status().isOk());
        JsonNode result = call(with("PAY-42", workflowId, api, prod, AttributeRole.OBJECT_ID, null, null));
        String query = linksOf(result, "Payment API", "log_search").get(0).get("query").asText();
        assertThat(query).endsWith("paymentId=\"PAY-42\"").doesNotContain("correlationId");
    }

    @Test
    void shouldLetAToolBoundIdentifierFieldReplaceTheGenericOne() throws Exception {
        putJson("/api/v1/products/" + productId + "/systems/" + api, new SystemRequest("Payment API", null, aks,
                "application", List.of(entry(splunk, null, field("app", "payment-api", null),
                field("@correlationId", "{identifier}", AttributeRole.CORRELATION_ID))), null, null)).andExpect(status().isOk());
        String query = linksOf(call("corr-1", null, api, prod), "Payment API", "log_search").get(0).get("query").asText();
        assertThat(query).endsWith("@correlationId=\"corr-1\"").doesNotContain(" correlationId=");
    }

    @Test
    void shouldTakeTheIndexFromWhicheverLayerSetsIt() throws Exception {
        putJson("/api/v1/products/" + productId + "/environments/" + prod, new com.flowark.model.environment.EnvironmentRequest(
                "production", null, false, List.of(entry(null, ToolCategory.LOGGING,
                field("index", "prod_payments", AttributeRole.INDEX))), null)).andExpect(status().isOk());
        putJson("/api/v1/products/" + productId, new ProductRequest("Linking", null, null, splunk, null, null, null, null))
                .andExpect(status().isOk());
        assertThat(linksOf(call(null, null, api, prod), "Payment API", "log_search").get(0).get("query").asText())
                .contains("index=\"prod_payments\"");
    }

    // ---------------------------------------------------------------------------------------------- deployment (LE-15..21)

    @Test
    void shouldTreatNoEnvironmentListsAsDeployedEverywhere() throws Exception {
        assertThat(row(call(null, workflowId, null, dev), "Payment API").get("deployed").asBoolean()).isTrue();
        assertThat(row(call(null, workflowId, null, prod), "Payment API").get("deployed").asBoolean()).isTrue();
    }

    @Test
    void shouldKeepASystemThatIsNotDeployedAsAWarningRowWithoutLinks() throws Exception {
        JsonNode result = call("corr-1", workflowId, null, prod);
        JsonNode row = row(result, "Fraud Check");
        assertThat(row.get("deployed").asBoolean()).isFalse();
        assertThat(row.get("warnings").get(0).asText()).contains("Not deployed in production");
        assertThat(row.get("deployedIn")).extracting(JsonNode::asText).containsExactly("dev");
        assertThat(linksOf(result, "Fraud Check", "log_search")).isEmpty();
        JsonNode missing = list(result.get("missingLinks")).stream()
                .filter(m -> "Fraud Check".equals(m.get("systemName").asText())).findFirst().orElseThrow();
        assertThat(missing.get("code").asText()).isEqualTo("not_deployed");
        assertThat(missing.get("reason").asText()).contains("does not run in environment production");
    }

    @Test
    void shouldBuildLinksForAnUndeployedSystemWhenAskedToShowThem() throws Exception {
        JsonNode result = call(with("corr-1", workflowId, null, prod, null, null, true));
        assertThat(row(result, "Fraud Check").get("deployed").asBoolean()).isFalse();
        assertThat(linksOf(result, "Fraud Check", "log_search")).hasSize(1);
    }

    @Test
    void shouldInvestigateALowerEnvironmentNormally() throws Exception {
        JsonNode result = call(null, null, fresh, dev);
        assertThat(row(result, "Fraud Check").get("deployed").asBoolean()).isTrue();
        assertThat(row(result, "Fraud Check").get("warnings")).isEmpty();
    }

    @Test
    void shouldRejectASystemEnvironmentListWiderThanItsPlatform() throws Exception {
        postJson("/api/v1/products/" + productId + "/systems", new SystemRequest("Too Wide", null, greenfield,
                "application", List.of(), null, null, List.of(dev, prod), null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("can only narrow")));
    }

    @Test
    void shouldReportTheNarrowedEnvironmentsOfASystem() throws Exception {
        JsonNode created = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/products/" + productId + "/systems/" + fresh)));
        assertThat(created.get("ownEnvironmentIds")).extracting(JsonNode::asLong).containsExactly(dev);
        assertThat(created.get("environmentIds")).extracting(JsonNode::asLong).containsExactly(dev);
    }

    @Test
    void shouldFollowTheEnvironmentForACallThatReplacesAnother() throws Exception {
        JsonNode devRows = call(null, workflowId, null, dev);
        assertThat(row(devRows, "Fraud Check").get("deployed").asBoolean()).isTrue();
        // the call api -> fraud is limited to dev, so in production Fraud Check has no active caller
        JsonNode prodRows = call(null, workflowId, null, prod);
        assertThat(row(prodRows, "Fraud Check").get("logsFromSystemIds")).isEmpty();
    }

    @Test
    void shouldDrawTheTopologyOfOneEnvironmentWithUndeployedSystemsFlaggedAndOtherCallsLeftOut() throws Exception {
        String path = "/api/v1/products/" + productId + "/workflows/" + workflowId + "/topology?environmentId=";
        JsonNode inDev = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path + dev))
                .andExpect(status().isOk()));
        assertThat(list(inDev.get("edges"))).hasSize(4);
        assertThat(list(inDev.get("nodes")).stream().filter(n -> "Fraud Check".equals(n.get("name").asText()))
                .findFirst().orElseThrow().get("deployed").asBoolean()).isTrue();
        JsonNode inProd = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path + prod))
                .andExpect(status().isOk()));
        assertThat(list(inProd.get("edges"))).hasSize(3);
        assertThat(list(inProd.get("nodes")).stream().filter(n -> "Fraud Check".equals(n.get("name").asText()))
                .findFirst().orElseThrow().get("deployed").asBoolean()).isFalse();
        JsonNode plain = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/products/" + productId + "/workflows/" + workflowId + "/topology")).andExpect(status().isOk()));
        assertThat(list(plain.get("edges"))).hasSize(4);
        assertThat(plain.get("nodes").get(0).has("deployed")).isFalse();
    }

    // ---------------------------------------------------------------------------------------------- tools (LE-22..27)

    @Test
    void shouldGiveEverySystemOnAPlatformTheToolsBoundOnIt() throws Exception {
        PlatformRequest request = new PlatformRequest("Bound", null, DeploymentModel.OTHER, null, null, null,
                Set.of(prod), List.of(entry(splunk, null, field("cluster", "c1", AttributeRole.CLUSTER))), null, null);
        long bound = createdId("/api/v1/products/" + productId + "/platforms", request);
        long sys = systemWith("On Bound", "application", bound, List.of(), null, null);
        JsonNode result = call(null, null, sys, prod);
        assertThat(linksOf(result, "On Bound", "log_search").get(0).get("query").asText()).contains("cluster=\"c1\"");
    }

    @Test
    void shouldLeaveOutAnExcludedToolWithoutAReason() throws Exception {
        JsonNode result = call("corr-1", null, db, prod);
        assertThat(linksOf(result, "Payments DB", "log_search")).isEmpty();
        assertThat(linksOf(result, "Payments DB", "service")).hasSize(1);
        assertThat(list(result.get("missingLinks")).stream().filter(m -> "Splunk".equals(m.path("toolName").asText())))
                .isEmpty();
    }

    @Test
    void shouldNotUseTheProductDefaultToolForADatabase() throws Exception {
        long plainDb = systemWith("Plain DB", "database", aks, List.of(), null, null);
        JsonNode result = call(null, null, plainDb, prod);
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("missingLinks").get(0).get("code").asText()).isEqualTo("no_tool");
    }

    @Test
    void shouldUseTheProductDefaultToolForAnApplicationWithNoTool() throws Exception {
        long plainApp = systemWith("Plain App", "application", aks, List.of(), null, null);
        JsonNode result = call(null, null, plainApp, prod);
        assertThat(linksOf(result, "Plain App", "log_search").get(0).get("toolName").asText()).isEqualTo("Splunk");
    }

    @Test
    void shouldNotSearchAnExternalSystem() throws Exception {
        JsonNode result = call("corr-1", workflowId, null, prod);
        assertThat(row(result, "Card Network").get("external").asBoolean()).isTrue();
        assertThat(linksOf(result, "Card Network", "log_search")).isEmpty();
        assertThat(list(result.get("missingLinks")).stream().filter(m -> "Card Network".equals(m.get("systemName").asText()))
                .findFirst().orElseThrow().get("code").asText()).isEqualTo("external_system");
    }

    @Test
    void shouldRejectExcludingAToolOfAnotherProduct() throws Exception {
        long other = product("Other");
        long otherEnv = environment(other, "production");
        long foreign = tool(other, "Foreign", ToolCategory.LOGGING, "splunk", otherEnv, "https://f.example.com");
        postJson("/api/v1/products/" + productId + "/systems", new SystemRequest("Bad Exclusion", null, aks,
                "application", List.of(), null, null, null, List.of(foreign))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("is not used by this product")));
    }

    // ---------------------------------------------------------------------------------------------- callers (LE-28..29)

    @Test
    void shouldPointASystemWithoutOwnLogsAtItsCallers() throws Exception {
        JsonNode result = call("corr-1", workflowId, null, prod);
        JsonNode row = row(result, "Payments DB");
        assertThat(row.get("logsFromSystemIds")).extracting(JsonNode::asLong).containsExactly(svc);
        assertThat(list(result.get("missingLinks")).stream().filter(m -> "logs_from_caller".equals(m.path("code").asText())))
                .hasSize(1);
        assertThat(linksOf(result, "Payments DB", "service")).hasSize(1);
    }

    @Test
    void shouldShowOnlyHealthAndDashboardsForADatabaseInvestigatedAlone() throws Exception {
        JsonNode result = call(null, null, db, prod);
        assertThat(row(result, "Payments DB").get("logsFromSystemIds")).isEmpty();
        assertThat(linksOf(result, "Payments DB", "log_search")).isEmpty();
        assertThat(linksOf(result, "Payments DB", "service")).hasSize(1);
    }

    // ---------------------------------------------------------------------------------------------- dashboards (LE-30..32)

    @Test
    void shouldFilterDashboardsByEnvironmentAndDropInheritedOnesOfAnExcludedTool() throws Exception {
        PlatformRequest request = new PlatformRequest("AKS", null, DeploymentModel.OTHER, null, null, null,
                Set.of(dev, prod), null, List.of(new Dashboard("Splunk board", "https://s.example.com/d/1", null, splunk, null,
                prod, null, null, null), new Dashboard("Dev board", "https://s.example.com/d/2", null, null, null, dev, null,
                null, null), new Dashboard("Cluster", "https://g.example.com/d/3", null, grafana, null, null, null, null,
                null)), null);
        putJson("/api/v1/products/" + productId + "/platforms/" + aks, request).andExpect(status().isOk());
        putJson("/api/v1/products/" + productId + "/systems/" + db, new SystemRequest("Payments DB", null, aks, "database",
                List.of(entry(apm, null, field("service", "payments-db", AttributeRole.SERVICE))),
                List.of(new Dashboard("DB CPU", "https://g.example.com/d/db", null, null, null, null, null, null, null)),
                null, null, List.of(splunk))).andExpect(status().isOk());
        JsonNode result = call(null, null, db, prod);
        List<String> names = list(result.get("dashboards")).stream().map(d -> d.get("name").asText()).toList();
        assertThat(names).contains("DB CPU", "Cluster").doesNotContain("Splunk board", "Dev board");
        JsonNode other = call(null, null, api, prod);
        assertThat(list(other.get("dashboards")).stream().map(d -> d.get("name").asText()).toList()).contains("Splunk board");
    }

    @Test
    void shouldLeaveWorkflowDashboardsOutOfASystemOnlyRequest() throws Exception {
        putJson("/api/v1/products/" + productId + "/workflows/" + workflowId, new com.flowark.model.workflow.WorkflowRequest(
                "Settle Payment", null, new com.flowark.model.workflow.EntryPoint(api,
                com.flowark.model.enums.HttpMethod.POST, "/payments"), false, Set.of(), List.of(api, svc),
                List.of(connection(api, svc, true)), null, null, List.of(new Dashboard("Flow SLO", "https://g.example.com/d/slo",
                null, null, null, null, null, null, null)), null)).andExpect(status().isOk());
        assertThat(call(null, null, api, prod).get("dashboards")).isEmpty();
        assertThat(call(null, workflowId, api, prod).get("dashboards")).hasSize(1);
    }

    // ---------------------------------------------------------------------------------------------- kinds (LE-33..36)

    @Test
    void shouldAskForAServiceFieldWhenTheApmEntryHasNone() throws Exception {
        long noService = systemWith("No Service", "application", aks, List.of(entry(apm, null,
                field("something", "x", null))), null, null);
        JsonNode result = call(null, null, noService, prod);
        JsonNode missing = list(result.get("missingLinks")).stream().filter(m -> "service".equals(m.path("kind").asText()))
                .findFirst().orElseThrow();
        assertThat(missing.get("code").asText()).isEqualTo("needs_attributes");
    }

    @Test
    void shouldOfferTheCategoryDefaultKindsWhenAToolHasNoLinks() throws Exception {
        JsonNode created = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/products/" + productId + "/tools")));
        JsonNode dynatrace = list(created).stream().filter(t -> "Dynatrace APM".equals(t.get("name").asText())).findFirst()
                .orElseThrow();
        assertThat(dynatrace.get("links")).extracting(JsonNode::asText).containsExactly("service", "trace", "problems");
        assertThat(linksOf(call("c", null, svc, prod), "Payment Service", "log_search")).hasSize(1);
    }

    @Test
    void shouldReportAToolWithoutAnAddressInTheEnvironment() throws Exception {
        long devSys = systemWith("Dev Sys", "application", aks, List.of(entry(apm, null,
                field("service", "dev-svc", AttributeRole.SERVICE))), null, null);
        JsonNode result = call("c", null, devSys, dev);
        assertThat(list(result.get("missingLinks")).stream().filter(m -> "no_address_in_environment"
                .equals(m.path("code").asText()))).hasSize(1);
    }

    @Test
    void shouldGiveNoLinksForAMetricsToolButKeepItsDashboards() throws Exception {
        long onlyMetrics = systemWith("Only Metrics", "application", aks, List.of(new AttributeEntry(null, grafana, null,
                List.of())), null, null);
        JsonNode result = call(null, null, onlyMetrics, prod);
        assertThat(result.get("links")).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------- errors only (LE-47..58)

    @Test
    void shouldAddTheErrorClauseToEveryLogSearchAndNothingElse() throws Exception {
        JsonNode result = call(with("corr-1", workflowId, null, prod, null, true, null));
        String query = linksOf(result, "Payment API", "log_search").get(0).get("query").asText();
        assertThat(query).contains("level=\"ERROR\"").endsWith("correlationId=\"corr-1\"");
        assertThat(wide(result, "log_search").get(0).get("query").asText()).contains("level=\"ERROR\"");
        assertThat(linksOf(result, "Payment API", "service").get(0).get("query").asText()).doesNotContain("level");
        assertThat(wide(result, "trace").get(0).get("query").asText()).doesNotContain("level");
    }

    @Test
    void shouldUseTheLevelFieldFromAttributesAndOrSeveralErrorValues() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Linking", null, null, splunk, null,
                List.of(entry(null, ToolCategory.LOGGING, field("correlationId", "{identifier}",
                        AttributeRole.CORRELATION_ID), field("severity", "error", AttributeRole.LEVEL))), null, null))
                .andExpect(status().isOk());
        String query = linksOf(call(with(null, null, api, prod, null, true, null)), "Payment API", "log_search").get(0)
                .get("query").asText();
        assertThat(query).contains("severity=\"error\"");
        assertThat(linksOf(call(with(null, null, api, prod, null, false, null)), "Payment API", "log_search").get(0)
                .get("query").asText()).doesNotContain("severity");
    }

    @Test
    void shouldAddTheErrorClauseToAnIdentifierOnlySearch() throws Exception {
        JsonNode result = call(with("corr-1", null, null, prod, null, true, null));
        String query = java.net.URLDecoder.decode(result.get("aggregatedLink").get("url").asText(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(query).contains("level=\"ERROR\" correlationId=\"corr-1\"");
    }

    // ---------------------------------------------------------------------------------------------- unknown vendors (LE-40..43)

    @Test
    void shouldKeepTheOldVendorKeysWorking() throws Exception {
        long kibana = tool(productId, "Kibana", ToolCategory.LOGGING, "elk", prod, "https://kibana.example.com");
        long sys = systemWith("Elk Sys", "application", aks, List.of(entry(kibana, null, field("ns", "pay", null))), null,
                null);
        JsonNode link = linksOf(call("c-1", null, sys, prod), "Elk Sys", "log_search").get(0);
        assertThat(link.get("url").asText()).startsWith("https://kibana.example.com/app/discover#/?_g=(time:(from:'2026-11-09");
        assertThat(link.get("query").asText()).contains("ns:\"pay\"").endsWith("correlationId:\"c-1\"");
    }

    @Test
    void shouldFillAToolsOwnPatternWithTheOldPlaceholderNames() throws Exception {
        long portal = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Portal", ToolCategory.LOGGING,
                "custom", null, "{{base_url}}/search?q={{correlation_id}}&from={{time_from}}&f={{filters}}", null, null, null,
                List.of(new ToolEnvironmentDto(prod, "https://portal.example.com")), null));
        long sys = systemWith("Portal Sys", "application", aks, List.of(entry(portal, null, field("ns", "pay", null))),
                null, null);
        String link = linksOf(call("c-1", null, sys, prod), "Portal Sys", "log_search").get(0).get("url").asText();
        assertThat(link).startsWith("https://portal.example.com/search?q=c-1&from=2026-11-09T10%3A00%3A00Z&f=");
    }
}
