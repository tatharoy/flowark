package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.attributes.AttributeChange;
import com.flowark.model.attributes.AttributeChangeSet;
import com.flowark.model.attributes.LogSampleRequest;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Attributes and Tools API: what reaches a system, learning from a sample, and changing fields. */
class AttributesIT extends AbstractApiIT {

    private long productId;
    private long dev;
    private long prod;
    private long splunk;
    private long apm;
    private long aks;
    private long onlyDev;
    private long api;
    private String base;

    private static AttributeField field(String name, String value, AttributeRole role) {
        return new AttributeField(null, null, null, name, value, role);
    }

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Attributes");
        dev = environment(productId, "dev");
        prod = environment(productId, "production");
        splunk = tool(productId, "Splunk", ToolCategory.LOGGING, "splunk", prod, "https://splunk.example.com");
        apm = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Datadog APM", ToolCategory.APM,
                "datadog", null, null, null, null, null, List.of(new ToolEnvironmentDto(dev, "https://dd.example.com")),
                null, List.of(LinkKind.SERVICE, LinkKind.TRACE)));
        aks = platform(productId, "AKS", dev, prod);
        onlyDev = platform(productId, "Dev only", dev);
        putJson("/api/v1/products/" + productId, new ProductRequest("Attributes", null, null, splunk, null,
                List.of(new AttributeEntry(null, null, null, List.of(field("correlationId", "{identifier}",
                        AttributeRole.CORRELATION_ID), field("index", "payments", AttributeRole.INDEX)))), null, null))
                .andExpect(status().isOk());
        putJson("/api/v1/products/" + productId + "/environments/" + prod, new com.flowark.model.environment.EnvironmentRequest(
                "production", null, false, List.of(new AttributeEntry(null, null, null, List.of(
                new AttributeField(null, prod, null, "env", "prod", AttributeRole.ENVIRONMENT_TAG),
                new AttributeField(null, dev, null, "env", "dev", AttributeRole.ENVIRONMENT_TAG)))), null))
                .andExpect(status().isOk());
        api = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null, aks,
                "application", List.of(new AttributeEntry(null, splunk, null, List.of(field("app", "payment-api", null),
                field("index", "payments_api", AttributeRole.INDEX))), new AttributeEntry(null, apm, null,
                List.of(field("service", "PaymentApi", AttributeRole.SERVICE)))), null, null));
        base = "/api/v1/products/" + productId;
    }

    private JsonNode fetch(String path) throws Exception {
        return json(mvc.perform(get(path)).andExpect(status().isOk()));
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> out = new ArrayList<>();
        array.forEach(out::add);
        return out;
    }

    // ---------------------------------------------------------------------------------------------------- catalog

    @Test
    void shouldListTheVendorsWithTheirLinkKindsAndAliases() throws Exception {
        List<JsonNode> dialects = list(fetch("/api/v1/catalog/dialects"));
        JsonNode splunk = dialects.stream().filter(d -> "splunk".equals(d.get("vendor").asText())).findFirst().orElseThrow();
        assertThat(list(splunk.get("links"))).extracting(JsonNode::asText).containsExactly("log_search");
        JsonNode elastic = dialects.stream().filter(d -> "elastic".equals(d.get("vendor").asText())).findFirst().orElseThrow();
        assertThat(list(elastic.get("aliases"))).extracting(JsonNode::asText).contains("elk", "kibana");
        assertThat(dialects).extracting(d -> d.get("vendor").asText()).doesNotContain("generic");
        // each vendor also carries a real example link, so the Tools screen can show what the built-in link looks like
        JsonNode example = list(splunk.get("examples")).get(0);
        assertThat(example.get("kind").asText()).isEqualTo("log_search");
        assertThat(example.get("url").asText()).startsWith(example.get("address").asText());
    }

    @Test
    void shouldListHowEachVendorCanBeHostedWithItsOwnExamples() throws Exception {
        List<JsonNode> dialects = list(fetch("/api/v1/catalog/dialects"));
        JsonNode dynatrace = dialects.stream().filter(d -> "dynatrace".equals(d.get("vendor").asText())).findFirst()
                .orElseThrow();
        // the vendor's own label, links and examples are those of the default hosting (SaaS)
        assertThat(list(dynatrace.get("links"))).hasSize(4);
        assertThat(list(dynatrace.get("examples")).get(0).get("url").asText()).contains("/ui/apps/");
        List<JsonNode> hostings = list(dynatrace.get("hostings"));
        assertThat(hostings).extracting(h -> h.get("label").asText())
                .containsExactly("Dynatrace Managed (self-hosted)", "Dynatrace SaaS");
        JsonNode managed = hostings.get(0);
        assertThat(managed.get("kind").asText()).isEqualTo("self_hosted");
        assertThat(managed.get("note").asText()).contains("not verified");
        assertThat(list(managed.get("links"))).extracting(JsonNode::asText).containsExactly("log_search");
        assertThat(list(managed.get("examples")).get(0).get("url").asText()).contains("/ui/log-monitoring");
        assertThat(list(managed.get("addressPatterns"))).isNotEmpty();
        assertThat(hostings.get(1).get("defaultHosting").asBoolean()).isTrue();
        JsonNode jaeger = dialects.stream().filter(d -> "jaeger".equals(d.get("vendor").asText())).findFirst()
                .orElseThrow();
        assertThat(list(jaeger.get("hostings"))).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------------- views

    @Test
    void shouldShowEveryStoredValueThatReachesASystemWithItsStatus() throws Exception {
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&toolId=" + splunk);
        assertThat(view.get("systemName").asText()).isEqualTo("Payment API");
        assertThat(list(view.get("layers"))).extracting(l -> l.get("layer").asText())
                .containsExactly("tool", "environment", "platform", "product", "system");
        JsonNode productIndex = list(view.get("rows")).stream().filter(r -> "product".equals(r.get("layer").asText())
                && "index".equals(r.get("name").asText())).findFirst().orElseThrow();
        assertThat(productIndex.get("status").asText()).isEqualTo("overridden");
        JsonNode systemIndex = list(view.get("rows")).stream().filter(r -> "system".equals(r.get("layer").asText())
                && "index".equals(r.get("name").asText())).findFirst().orElseThrow();
        assertThat(systemIndex.get("status").asText()).isEqualTo("used");
        JsonNode devEnv = list(view.get("rows")).stream().filter(r -> "env".equals(r.get("name").asText())
                && "dev".equals(r.get("value").asText())).findFirst().orElseThrow();
        assertThat(devEnv.get("status").asText()).isEqualTo("other_environment");
        JsonNode effective = list(view.get("effective")).stream().filter(e -> "index".equals(e.get("name").asText()))
                .findFirst().orElseThrow();
        assertThat(effective.get("value").asText()).isEqualTo("payments_api");
        assertThat(effective.get("layer").asText()).isEqualTo("system");
        assertThat(list(effective.get("overridden"))).extracting(JsonNode::asText).containsExactly("product");
        assertThat(effective.get("usedInQuery").asBoolean()).isTrue();
    }

    @Test
    void shouldGiveTheFinalQueryPerToolAndKindAndTheToolsHiddenInTheEnvironment() throws Exception {
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&identifier=corr-1");
        JsonNode logs = list(view.get("queries")).stream().filter(q -> "log_search".equals(q.get("kind").asText()))
                .findFirst().orElseThrow();
        assertThat(logs.get("toolName").asText()).isEqualTo("Splunk");
        assertThat(logs.get("query").asText()).isEqualTo("search env=\"prod\" index=\"payments_api\" app=\"payment-api\" "
                + "correlationId=\"corr-1\"");
        JsonNode noAddress = list(view.get("queries")).stream().filter(q -> "service".equals(q.get("kind").asText()))
                .findFirst().orElseThrow();
        assertThat(noAddress.get("missing").asText()).isEqualTo("no_address_in_environment");
        assertThat(list(view.get("hiddenTools"))).extracting(JsonNode::asText).containsExactly("Datadog APM");
    }

    @Test
    void shouldAcceptTheLowercaseWireValueOfTheIdentifierRoleAndSearchByIt() throws Exception {
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod
                + "&identifierRole=correlation_id&identifier=corr-9");
        JsonNode logs = list(view.get("queries")).stream().filter(q -> "log_search".equals(q.get("kind").asText()))
                .findFirst().orElseThrow();
        assertThat(logs.get("query").asText()).endsWith("correlationId=\"corr-9\"");
        mvc.perform(get(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&identifierRole=nope"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldShowTheValuesOfTheWorkflowLayerWhenAWorkflowIsGiven() throws Exception {
        long wf = workflowId(productId, new com.flowark.model.workflow.WorkflowRequest("Flow", null,
                new com.flowark.model.workflow.EntryPoint(api, com.flowark.model.enums.HttpMethod.POST, "/x"), false,
                java.util.Set.of(), List.of(api), List.of(), null, List.of(new AttributeEntry(null, null, null,
                List.of(field("flow", "settle", null)))), null, null));
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&workflowId=" + wf
                + "&toolId=" + splunk);
        assertThat(list(view.get("layers"))).extracting(l -> l.get("layer").asText()).endsWith("system", "workflow");
        assertThat(list(view.get("effective"))).extracting(e -> e.get("name").asText()).contains("flow");
    }

    @Test
    void shouldRejectASystemThatIsNotDeployedInTheEnvironmentAndUnknownIds() throws Exception {
        long devOnly = createdId(base + "/systems", new SystemRequest("Dev Only", null, onlyDev, "application", List.of(),
                null, null));
        mvc.perform(get(base + "/systems/" + devOnly + "/attributes?environmentId=" + prod))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("not available")));
        mvc.perform(get(base + "/systems/9999/attributes?environmentId=" + prod)).andExpect(status().isNotFound());
        mvc.perform(get(base + "/systems/" + api + "/attributes")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldShowWhatIsCommonToEverySystemWithoutASystem() throws Exception {
        JsonNode view = fetch(base + "/attributes?environmentId=" + prod);
        assertThat(view.has("systemId")).isFalse();
        assertThat(list(view.get("rows"))).extracting(r -> r.get("layer").asText()).contains("environment", "product");
        assertThat(list(view.get("effective"))).extracting(e -> e.get("name").asText()).contains("index");
    }

    // ---------------------------------------------------------------------------------------------------- detection

    private JsonNode detect(String sample, Long system, Long environment) throws Exception {
        return json(postJson(base + "/attributes/detect", new LogSampleRequest(sample, system, null, null, environment, null))
                .andExpect(status().isOk()));
    }

    private static JsonNode named(JsonNode result, String name) {
        return list(result.get("fields")).stream().filter(f -> name.equals(f.get("name").asText())).findFirst().orElseThrow();
    }

    @Test
    void shouldProposeRolesAndTargetsForAnAppLogLine() throws Exception {
        JsonNode result = detect("2026-11-09T10:00:00Z level=INFO service=payment-api env=prod correlationId=abc-123 "
                + "kubernetes.cluster=aks-prod-weu msg=done", api, null);
        assertThat(result.get("format").asText()).isEqualTo("keyvalue");
        assertThat(named(result, "level").get("confidence").asText()).isEqualTo("ignored");
        JsonNode id = named(result, "correlationId");
        assertThat(id.get("role").asText()).isEqualTo("correlation_id");
        assertThat(id.get("valueToSave").asText()).isEqualTo("{identifier}");
        assertThat(id.get("targetType").asText()).isEqualTo("product");
        assertThat(id.get("confidence").asText()).isEqualTo("auto");
        JsonNode cluster = named(result, "kubernetes.cluster");
        assertThat(cluster.get("role").asText()).isEqualTo("cluster");
        assertThat(cluster.get("targetType").asText()).isEqualTo("platform");
        assertThat(cluster.get("targetName").asText()).isEqualTo("AKS");
        JsonNode service = named(result, "service");
        assertThat(service.get("role").asText()).isEqualTo("service");
        assertThat(service.get("targetType").asText()).isEqualTo("system");
        JsonNode env = named(result, "env");
        assertThat(env.get("role").asText()).isEqualTo("environment_tag");
        assertThat(env.get("reason").asText()).contains("Already saved");
    }

    @Test
    void shouldAskForConfirmationWhenNothingTellsWhereAFieldBelongs() throws Exception {
        JsonNode result = detect("cluster=c1 region=eu-west-1 tenant=acme", null, null);
        assertThat(named(result, "cluster").get("confidence").asText()).isEqualTo("confirm");
        assertThat(named(result, "cluster").get("reason").asText()).contains("platform");
        assertThat(named(result, "tenant").get("role").asText()).isEqualTo("other");
        assertThat(named(result, "tenant").get("confidence").asText()).isEqualTo("confirm");
    }

    @Test
    void shouldReadJsonAccessLogsKubernetesPrefixesAndQueries() throws Exception {
        JsonNode json = detect("{\"level\":\"info\",\"service\":{\"name\":\"pay\"},\"traceId\":\"t-1\"}", null, null);
        assertThat(json.get("format").asText()).isEqualTo("json");
        assertThat(named(json, "service.name").get("role").asText()).isEqualTo("service");
        assertThat(named(json, "traceId").get("role").asText()).isEqualTo("correlation_id");
        JsonNode access = detect("10.0.0.1 - - [09/Nov/2026:10:00:00 +0000] \"GET /payments/PAY-2026-1234/settle?x=1 "
                + "HTTP/1.1\" 200 12", null, null);
        assertThat(access.get("format").asText()).isEqualTo("access_log");
        assertThat(named(access, "paymentId").get("role").asText()).isEqualTo("object_id");
        JsonNode prefix = detect("payments/payment-api-7d9f container-1 started", null, null);
        assertThat(prefix.get("format").asText()).isEqualTo("kubernetes_prefix");
        assertThat(named(prefix, "kubernetes.namespace").get("value").asText()).isEqualTo("payments");
        JsonNode query = detect("search index=payments sourcetype=app host=h1", null, null);
        assertThat(query.get("format").asText()).isEqualTo("query");
        assertThat(named(query, "sourcetype").get("role").asText()).isEqualTo("stream");
    }

    @Test
    void shouldGiveTheSameOutputForTheSameInputAndRejectBadSamples() throws Exception {
        assertThat(detect("a=1 b=2", null, null)).isEqualTo(detect("a=1 b=2", null, null));
        postJson(base + "/attributes/detect", new LogSampleRequest("  ", null, null, null, null, null))
                .andExpect(status().isBadRequest());
        postJson(base + "/attributes/detect", new LogSampleRequest("a=1 ".repeat(20_000), null, null, null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("64 KB")));
        postJson(base + "/attributes/detect", new LogSampleRequest("a=1", 9999L, null, null, null, null))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------------------------------------------- changes

    private AttributeChange set(String ownerType, long ownerId, String name, String value) {
        return new AttributeChange("set", ownerType, ownerId, "any", null, null, name, value, null, null, null);
    }

    @Test
    void shouldReportThePlanWithoutWritingOnADryRun() throws Exception {
        JsonNode plan = json(postJson(base + "/attributes/changes?dryRun=true", new AttributeChangeSet(List.of(
                set("system", api, "team", "payments"), set("system", api, "app", "payment-api")))).andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isTrue();
        assertThat(plan.get("applied").asBoolean()).isFalse();
        assertThat(list(plan.get("items"))).extracting(i -> i.get("outcome").asText()).containsExactly("create", "create");
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&toolId=" + splunk);
        assertThat(list(view.get("rows"))).extracting(r -> r.get("name").asText()).doesNotContain("team");
    }

    @Test
    void shouldApplyCreateUpdateUnchangedAndRemoveTogether() throws Exception {
        AttributeChange toolBound = new AttributeChange("set", "system", api, "tool", splunk, null, "app", "payment-api-v2",
                null, null, null);
        JsonNode plan = json(postJson(base + "/attributes/changes", new AttributeChangeSet(List.of(
                set("system", api, "team", "payments"), toolBound,
                new AttributeChange("set", "system", api, "tool", splunk, null, "index", "payments_api",
                        AttributeRole.INDEX, null, null),
                new AttributeChange("remove", "system", api, "tool", splunk, null, "app", null, null, null, null))))
                .andExpect(status().isOk()));
        assertThat(plan.get("applied").asBoolean()).isTrue();
        assertThat(list(plan.get("items"))).extracting(i -> i.get("outcome").asText())
                .containsExactly("create", "update", "unchanged", "delete");
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&toolId=" + splunk);
        List<String> names = list(view.get("rows")).stream().filter(r -> "system".equals(r.get("layer").asText()))
                .map(r -> r.get("name").asText() + "=" + r.get("value").asText()).toList();
        assertThat(names).contains("team=payments", "index=payments_api").doesNotContain("app=payment-api-v2");
    }

    @Test
    void shouldWriteNothingWhenAnyChangeIsInvalidAndNameTheFailingChange() throws Exception {
        JsonNode plan = json(postJson(base + "/attributes/changes", new AttributeChangeSet(List.of(
                set("system", api, "team", "payments"), set("system", 9999L, "x", "y"),
                set("system", api, "bad name", "v"),
                new AttributeChange("set", "system", api, "tool", 9999L, null, "x", "y", null, null, null),
                new AttributeChange("nope", "system", api, "any", null, null, "x", "y", null, null, null),
                new AttributeChange("set", "system", api, "any", null, null, "x", "y", null, 9999L, null))))
                .andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isFalse();
        assertThat(plan.get("applied").asBoolean()).isFalse();
        assertThat(list(plan.get("errors"))).extracting(e -> e.get("path").asText())
                .containsExactly("/changes/1", "/changes/2", "/changes/3", "/changes/4", "/changes/5");
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&toolId=" + splunk);
        assertThat(list(view.get("rows"))).extracting(r -> r.get("name").asText()).doesNotContain("team");
    }

    @Test
    void shouldSaveFieldsOnAnyObjectAndScopeThemToAnEnvironment() throws Exception {
        postJson(base + "/attributes/changes", new AttributeChangeSet(List.of(
                new AttributeChange("set", "platform", aks, "any", null, null, "kubernetes.cluster", "aks-prod",
                        AttributeRole.CLUSTER, prod, null),
                set("product", productId, "team", "sre"), set("environment", prod, "tier", "gold"),
                set("tool", splunk, "app_name", "x")))).andExpect(status().isOk());
        JsonNode view = fetch(base + "/systems/" + api + "/attributes?environmentId=" + prod + "&toolId=" + splunk);
        assertThat(list(view.get("effective"))).extracting(e -> e.get("name").asText())
                .contains("kubernetes.cluster", "team", "tier", "app_name");
        JsonNode inDev = fetch(base + "/systems/" + api + "/attributes?environmentId=" + dev + "&toolId=" + splunk);
        assertThat(list(inDev.get("effective"))).extracting(e -> e.get("name").asText()).doesNotContain("kubernetes.cluster");
    }

    @Test
    void shouldRoundTripToolLinksAndSystemLimitsThroughTheProductDefinition() throws Exception {
        long db = createdId(base + "/systems", new SystemRequest("DB", null, aks, "database", List.of(), null, null,
                List.of(prod), List.of(splunk)));
        JsonNode exported = fetch(base + "/configuration");
        JsonNode datadog = list(exported.get("tools")).stream().filter(t -> "Datadog APM".equals(t.get("name").asText()))
                .findFirst().orElseThrow();
        assertThat(list(datadog.get("links"))).extracting(JsonNode::asText).containsExactly("service", "trace");
        JsonNode system = list(exported.get("systems")).stream().filter(s -> "DB".equals(s.get("name").asText()))
                .findFirst().orElseThrow();
        assertThat(system.get("environments").get(0).asLong()).isEqualTo(prod);
        assertThat(system.get("excludedTools").get(0).asLong()).isEqualTo(splunk);
        JsonNode plan = json(putJson(base + "/configuration?mode=merge", exported).andExpect(status().isOk()));
        assertThat(plan.get("errors")).isEmpty();
        assertThat(fetch(base + "/systems/" + db).get("excludedToolIds").get(0).asLong()).isEqualTo(splunk);
        postJson(base + "/systems", new SystemRequest("Bad", null, onlyDev, "database", List.of(), null, null,
                List.of(prod), null)).andExpect(status().isBadRequest());
    }
}
