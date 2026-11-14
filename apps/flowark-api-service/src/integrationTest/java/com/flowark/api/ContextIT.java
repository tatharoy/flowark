package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which attribute fields a link is built from: layers, specificity, environments, regions and exclusions. */
class ContextIT extends AbstractApiIT {

    private static final String CLUSTER = "kubernetes.cluster";

    private long productId;
    private long dev;
    private long prod;
    private long splunk;
    private long aks;
    private long system;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        dev = environment(productId, "dev");
        prod = environment(productId, "production", true);
        splunk = tool(productId, "Splunk", "splunk", dev, "https://splunk-dev.example.com");
        putJson("/api/v1/products/" + productId + "/tools/" + splunk, new ToolRequest("Splunk", ToolCategory.LOGGING,
                "splunk", null, null, null, null, null, List.of(new ToolEnvironmentDto(dev, "https://splunk-dev.example.com"),
                new ToolEnvironmentDto(prod, "https://splunk.example.com")), null)).andExpect(status().isOk());
        aks = cloudPlatform("AKS", true, loggingEntry(
                new AttributeField(null, prod, "eastus", CLUSTER, "aks-prod-eastus"),
                new AttributeField(null, prod, "northcentralus", CLUSTER, "aks-prod-ncus"),
                new AttributeField(null, dev, null, CLUSTER, "aks-dev")));
        system = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Pay", null, aks,
                "application", List.of(new AttributeEntry(null, splunk, null,
                List.of(field("kubernetes.namespace", "payments")))), null, null));
        base = "/api/v1/products/" + productId + "/investigations";
    }

    private AttributeEntry loggingEntry(AttributeField... fields) {
        return new AttributeEntry(ToolCategory.LOGGING, null, null, List.of(fields));
    }

    private long cloudPlatform(String name, boolean withDefault, AttributeEntry... entries) throws Exception {
        PlatformRequest request = new PlatformRequest(name, null, DeploymentModel.CLOUD, CloudProvider.AZURE,
                List.of(new Location("eastus", null, withDefault), new Location("northcentralus", null, false)),
                PlatformType.KUBERNETES, Set.of(), List.of(entries), null, null);
        return createdId("/api/v1/products/" + productId + "/platforms", request);
    }

    private JsonNode investigate(Long environment, String region, List<String> exclude) throws Exception {
        return json(postJson(base, new InvestigationRequest("ord-1", null, system, environment, region, exclude, null,
                null)).andExpect(status().isOk()));
    }

    private static String value(JsonNode link, String fieldName) {
        for (JsonNode f : link.get("context")) {
            if (fieldName.equals(f.get("fieldName").asText())) {
                return f.get("value").asText() + "@" + f.get("source").asText();
            }
        }
        return null;
    }

    @Test
    void shouldUseThePlatformDefaultLocationWhenNoRegionIsRequested() throws Exception {
        JsonNode link = investigate(prod, null, null).get("links").get(0);
        assertThat(link.get("region").asText()).isEqualTo("eastus");
        assertThat(value(link, CLUSTER)).isEqualTo("aks-prod-eastus@platform");
        assertThat(value(link, "kubernetes.namespace")).isEqualTo("payments@system");
        assertThat(link.get("filters").asText()).contains("kubernetes.cluster=\"aks-prod-eastus\"")
                .contains("kubernetes.namespace=\"payments\"");
        assertThat(link.get("url").asText()).contains("kubernetes.cluster%3D%22aks-prod-eastus%22");
    }

    @Test
    void shouldUseTheRequestedRegionInsteadOfTheDefault() throws Exception {
        JsonNode result = investigate(prod, "northcentralus", null);
        assertThat(result.get("regionUsed").asText()).isEqualTo("northcentralus");
        assertThat(value(result.get("links").get(0), CLUSTER)).isEqualTo("aks-prod-ncus@platform");
    }

    @Test
    void shouldReportAnUnknownRegionAsAMissingLinkAndRejectItInThePreview() throws Exception {
        JsonNode result = investigate(prod, "moon", null);
        assertThat(result.get("links")).isEmpty();
        assertThat(result.get("missingLinks").get(0).get("reason").asText()).contains("not a location");
        mvc.perform(get(base + "/context").param("systemId", String.valueOf(system))
                        .param("environmentId", String.valueOf(prod)).param("region", "moon"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("moon")));
    }

    @Test
    void shouldIgnoreARegionForEnvironmentsThatAreNotMultiRegion() throws Exception {
        JsonNode link = investigate(dev, "eastus", null).get("links").get(0);
        assertThat(link.has("region")).isFalse();
        assertThat(value(link, CLUSTER)).isEqualTo("aks-dev@platform");
        assertThat(link.get("warnings").toString()).contains("not multi-region");
    }

    @Test
    void shouldUseOnlyRegionlessFieldsAndWarnWhenThereIsNoDefaultLocation() throws Exception {
        long noDefault = cloudPlatform("AKS without default", false, loggingEntry(
                new AttributeField(null, prod, "eastus", CLUSTER, "regional"),
                new AttributeField(null, null, null, "team", "payments")));
        long sys = system(productId, "No Default", "application", splunk, noDefault);
        JsonNode link = json(postJson(base, new InvestigationRequest("x", null, sys, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(link.has("region")).isFalse();
        assertThat(value(link, "team")).isEqualTo("payments@platform");
        assertThat(value(link, CLUSTER)).isNull();
        assertThat(link.get("warnings").toString()).contains("no default location");
    }

    @Test
    void shouldLetTheSystemOverrideThePlatformAndTheWorkflowOverrideTheSystem() throws Exception {
        long sys = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Override", null, aks,
                "application", List.of(new AttributeEntry(null, splunk, null, List.of(field(CLUSTER, "system-cluster")))),
                null, null));
        JsonNode bySystem = json(postJson(base, new InvestigationRequest("x", null, sys, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(value(bySystem, CLUSTER)).isEqualTo("system-cluster@system");

        long wf = workflowId(productId, new com.flowark.model.workflow.WorkflowRequest("Flow", null,
                new com.flowark.model.workflow.EntryPoint(sys, com.flowark.model.enums.HttpMethod.GET, "/x"), false,
                Set.of(), List.of(sys), null, null, List.of(loggingEntry(field(CLUSTER, "workflow-cluster"))), null,
                null));
        JsonNode byWorkflow = json(postJson(base, new InvestigationRequest("x", wf, null, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(value(byWorkflow, CLUSTER)).isEqualTo("workflow-cluster@workflow");
    }

    @Test
    void shouldLetTheProductLayerOverrideThePlatformWithoutChangingIt() throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, splunk, null,
                List.of(loggingEntry(field(CLUSTER, "product-cluster"), field("team", "payments"))), null, null))
                .andExpect(status().isOk());
        JsonNode link = investigate(prod, null, null).get("links").get(0);
        assertThat(value(link, CLUSTER)).isEqualTo("product-cluster@product");
        assertThat(value(link, "team")).isEqualTo("payments@product");
        mvc.perform(get("/api/v1/products/" + productId + "/platforms/" + aks))
                .andExpect(jsonPath("$.attributes[0].fields[0].value", containsString("aks")));
    }

    @Test
    void shouldPreferAToolBoundEntryOverATypeOnlyEntryInTheSameLayer() throws Exception {
        long both = createdId("/api/v1/products/" + productId + "/platforms", new PlatformRequest("Both", null,
                DeploymentModel.OTHER, null, null, null, Set.of(), List.of(
                loggingEntry(field("owner", "type-level")),
                new AttributeEntry(null, splunk, null, List.of(field("owner", "tool-level"))),
                new AttributeEntry(null, null, null, List.of(field("owner", "untyped")))), null, null));
        long sys = system(productId, "Both Sys", "application", null, both);
        JsonNode link = json(postJson(base, new InvestigationRequest("x", null, sys, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(value(link, "owner")).isEqualTo("tool-level@platform");
        assertThat(link.get("warnings")).isEmpty();
    }

    @Test
    void shouldWarnWhenEquallySpecificEntriesDisagree() throws Exception {
        long clash = createdId("/api/v1/products/" + productId + "/platforms", new PlatformRequest("Clash", null,
                DeploymentModel.OTHER, null, null, null, Set.of(), List.of(
                loggingEntry(field("owner", "first")), loggingEntry(field("owner", "second"))), null, null));
        long sys = system(productId, "Clash Sys", "application", splunk, clash);
        JsonNode link = json(postJson(base, new InvestigationRequest("x", null, sys, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(value(link, "owner")).isEqualTo("first@platform");
        assertThat(link.get("warnings").toString()).contains("Conflicting values for 'owner'");
    }

    @Test
    void shouldLeaveExcludedFieldsOutOfTheQueryButKeepThemInTheContext() throws Exception {
        JsonNode link = investigate(prod, null, List.of("kubernetes.namespace")).get("links").get(0);
        assertThat(link.get("filters").asText()).doesNotContain("namespace");
        boolean listed = false;
        for (JsonNode f : link.get("context")) {
            if ("kubernetes.namespace".equals(f.get("fieldName").asText())) {
                listed = true;
                assertThat(f.get("usedInQuery").asBoolean()).isFalse();
            }
        }
        assertThat(listed).isTrue();
    }

    @Test
    void shouldExposeAttributeValuesToCustomTemplates() throws Exception {
        long custom = createdId("/api/v1/products/" + productId + "/tools", new ToolRequest("Portal",
                ToolCategory.LOGGING, "custom", null, "{{base_url}}/s?id={{correlation_id}}&ns={{attr.kubernetes.namespace}}",
                Map.of(), null, null, List.of(new ToolEnvironmentDto(prod, "https://portal.example.com")), null));
        long sys = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Portal Sys", null, aks,
                "application", List.of(new AttributeEntry(null, custom, null, List.of(field("kubernetes.namespace",
                "billing")))), null, null));
        JsonNode link = json(postJson(base, new InvestigationRequest("a1", null, sys, prod, null, null, null, null)))
                .get("links").get(0);
        assertThat(link.get("url").asText()).isEqualTo("https://portal.example.com/s?id=a1&ns=billing");
        assertThat(link.get("unresolvedVariables")).isEmpty();
    }

    @Test
    void shouldPreviewTheContextOfASystemWithoutRunningAnInvestigation() throws Exception {
        mvc.perform(get(base + "/context").param("systemId", String.valueOf(system))
                        .param("environmentId", String.valueOf(prod)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].toolName").value("Splunk"))
                .andExpect(jsonPath("$[0].region").value("eastus"))
                .andExpect(jsonPath("$[0].fields[0].source").value("platform"))
                .andExpect(jsonPath("$[0].filters", containsString("kubernetes.cluster")));
    }

    @Test
    void shouldNotApplyFieldsScopedToAnotherEnvironment() throws Exception {
        JsonNode link = investigate(prod, "eastus", null).get("links").get(0);
        assertThat(value(link, CLUSTER)).doesNotContain("aks-dev");
        JsonNode devLink = investigate(dev, null, null).get("links").get(0);
        assertThat(devLink.get("filters").asText()).doesNotContain("aks-prod");
    }
}
