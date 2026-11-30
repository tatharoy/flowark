package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Platforms, systems and workflows as JSON: read the current definition, validate, dry run, apply (merge and sync) and
 * edit one item, for every kind, with the messages a person needs to fix a document.
 */
class DefinitionIT extends AbstractApiIT {

    private long org;
    private long product;
    private long sharedPlatformId;
    private String products;
    private String orgPlatforms;

    @BeforeEach
    void setUp() throws Exception {
        org = organization("Definition Org");
        product = createdId("/api/v1/products", new ProductRequest("Definitions", null, null, null, null, null, null,
                null, org));
        products = "/api/v1/products/" + product;
        orgPlatforms = "/api/v1/organizations/" + org + "/platforms";
        sharedPlatformId = createdId(orgPlatforms, new PlatformRequest("Shared cluster", null, DeploymentModel.ON_PREM,
                null, null, null, null, null, null, null));
        mvc.perform(put(products + "/scope/platforms/" + sharedPlatformId)).andExpect(status().isOk());
    }

    private static Map<String, Object> body(String content, String mode, Boolean dryRun, Boolean prune) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        if (mode != null) {
            body.put("mode", mode);
        }
        if (dryRun != null) {
            body.put("dryRun", dryRun);
        }
        if (prune != null) {
            body.put("prune", prune);
        }
        return body;
    }

    private ResultActions validate(String base, String content, String mode) throws Exception {
        return postJson(base + "/definitions/validate", body(content, mode, null, null));
    }

    private ResultActions apply(String base, String content, String mode, Boolean dryRun, Boolean prune)
            throws Exception {
        return putJson(base + "/definitions", body(content, mode, dryRun, prune));
    }

    private long idOf(String base, String name) throws Exception {
        String key = base.endsWith("/platforms") ? "" : "content";
        JsonNode list = json(mvc.perform(get(base)));
        JsonNode items = key.isEmpty() ? list : list.get(key);
        for (JsonNode item : items) {
            if (name.equals(item.get("name").asText())) {
                return item.get("id").asLong();
            }
        }
        throw new AssertionError(name + " not found in " + base);
    }

    private String system(String name, String platform) {
        return "{\"name\":\"" + name + "\",\"type\":\"application\",\"platform\":\"" + platform + "\"}";
    }

    // ---- organization platforms ---------------------------------------------------------------------------------

    @Test
    void shouldViewOrganizationPlatformsAsDeterministicJsonWithoutIds() throws Exception {
        mvc.perform(get(orgPlatforms + "/definitions")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].name", is("Shared cluster")))
                .andExpect(jsonPath("$[0].id").doesNotExist())
                .andExpect(jsonPath("$[0].deploymentModel", is("on-prem")));
        mvc.perform(get(orgPlatforms + "/" + sharedPlatformId + "/definition")).andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Shared cluster")));
        mvc.perform(get(orgPlatforms + "/99999/definition")).andExpect(status().isNotFound());
    }

    @Test
    void shouldCreateAndUpdateOrganizationPlatformsFromAList() throws Exception {
        String list = "[{\"name\":\"Shared cluster\",\"description\":\"Edited\",\"deploymentModel\":\"on-prem\"},"
                + "{\"name\":\"Azure AKS\",\"deploymentModel\":\"cloud\",\"provider\":\"azure\",\"type\":\"aks\","
                + "\"locations\":[{\"name\":\"eastus\",\"default\":true}]}]";
        validate(orgPlatforms, list, null).andExpect(status().isOk()).andExpect(jsonPath("$.valid", is(true)))
                .andExpect(jsonPath("$.items[0].action", is("update")))
                .andExpect(jsonPath("$.items[0].changes", hasItem("description")))
                .andExpect(jsonPath("$.items[1].action", is("create"))).andExpect(jsonPath("$.applied", is(false)));
        apply(orgPlatforms, list, "merge", null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(orgPlatforms)).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get(orgPlatforms + "/" + sharedPlatformId)).andExpect(jsonPath("$.description", is("Edited")));
        // the same list again changes nothing
        apply(orgPlatforms, list, "merge", null, null).andExpect(jsonPath("$.items[0].action", is("unchanged")))
                .andExpect(jsonPath("$.items[1].action", is("unchanged")));
    }

    @Test
    void shouldAcceptVersionOnePlatformTypesAndStoreTheirKind() throws Exception {
        String list = "[{\"name\":\"Old lambda\",\"deploymentModel\":\"cloud\",\"provider\":\"aws\",\"type\":\"lambda\"},"
                + "{\"name\":\"Old WebLogic\",\"deploymentModel\":\"on-prem\",\"type\":\"WEBLOGIC\"},"
                + "{\"name\":\"Salesforce\",\"deploymentModel\":\"saas\",\"type\":\"crm\"}]";
        validate(orgPlatforms, list, null).andExpect(jsonPath("$.valid", is(true)));
        apply(orgPlatforms, list, "merge", null, null).andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(orgPlatforms + "/definitions"))
                .andExpect(jsonPath("$[?(@.name == 'Old lambda')].type", hasItem("serverless")))
                .andExpect(jsonPath("$[?(@.name == 'Old WebLogic')].type", hasItem("application_server")))
                .andExpect(jsonPath("$[?(@.name == 'Salesforce')].type", hasItem("crm")));
        validate(orgPlatforms, "[{\"name\":\"Odd\",\"deploymentModel\":\"other\",\"type\":\"openshift\"}]", null)
                .andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("type")));
    }

    @Test
    void shouldAcceptOneObjectInsteadOfAList() throws Exception {
        apply(orgPlatforms, "{\"name\":\"Lone\",\"deploymentModel\":\"saas\"}", null, null, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].action", is("create")));
    }

    @Test
    void shouldEditOneOrganizationPlatformAndKeepItsId() throws Exception {
        String edited = "{\"name\":\"Renamed cluster\",\"deploymentModel\":\"on-prem\"}";
        postJson(orgPlatforms + "/" + sharedPlatformId + "/definition/validate", body(edited, null, null, null))
                .andExpect(jsonPath("$.valid", is(true))).andExpect(jsonPath("$.items[0].action", is("update")))
                .andExpect(jsonPath("$.items[0].changes", hasItem("name")));
        putJson(orgPlatforms + "/" + sharedPlatformId + "/definition", body(edited, null, null, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(orgPlatforms + "/" + sharedPlatformId)).andExpect(jsonPath("$.name", is("Renamed cluster")));
        mvc.perform(get(orgPlatforms)).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldRefuseEditingOnePlatformWithAListOfTwo() throws Exception {
        postJson(orgPlatforms + "/" + sharedPlatformId + "/definition/validate", body(
                "[{\"name\":\"a\",\"deploymentModel\":\"saas\"},{\"name\":\"b\",\"deploymentModel\":\"saas\"}]", null,
                null, null)).andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("exactly one object")));
    }

    @Test
    void shouldDeleteWhatAnOrganizationPlatformSyncLeavesOutUnlessAProductUsesIt() throws Exception {
        long extra = createdId(orgPlatforms, new PlatformRequest("Extra", null, DeploymentModel.SAAS, null, null, null,
                null, null, null, null));
        // used by the product, so the platform the list leaves out cannot be deleted
        String onlyExtra = "[{\"name\":\"Extra\",\"deploymentModel\":\"saas\"}]";
        validate(orgPlatforms, onlyExtra, "sync").andExpect(status().isOk()).andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("used by product(s) Definitions")));

        String keep = "[{\"name\":\"Shared cluster\",\"deploymentModel\":\"on-prem\"}]";
        apply(orgPlatforms, keep, "sync", false, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[1].action", is("delete"))).andExpect(jsonPath("$.items[1].name", is("Extra")))
                .andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(orgPlatforms + "/" + extra)).andExpect(status().isNotFound());
        mvc.perform(get(orgPlatforms + "/" + sharedPlatformId)).andExpect(status().isOk());
    }

    @Test
    void shouldExplainEveryProblemOfABadOrganizationPlatformDocument() throws Exception {
        validate(orgPlatforms, "[{\"name\":\"x\",\"deploymentModel\":\"cloud\",\"colour\":\"red\"}]", null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("[0]")))
                .andExpect(jsonPath("$.errors[0]", containsString("colour")));
        validate(orgPlatforms, "[{\"name\":\"x\",\"deploymentModel\":\"on-prem\",\"environments\":[\"nowhere\"]}]", null)
                .andExpect(jsonPath("$.errors[0]", containsString("[0].environments[0]")))
                .andExpect(jsonPath("$.errors[0]", containsString("nowhere")));
        validate(orgPlatforms, "{not json", null).andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("not valid JSON")));
        validate(orgPlatforms, "[]", null).andExpect(jsonPath("$.errors[0]", containsString("empty")));
        validate(orgPlatforms, "42", null).andExpect(jsonPath("$.errors[0]", containsString("object")));
        apply(orgPlatforms, "[{\"name\":\"x\"}]", null, null, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].message", containsString("deploymentModel")));
        mvc.perform(get(orgPlatforms)).andExpect(jsonPath("$", hasSize(1)));
    }

    // ---- private platforms of a product -------------------------------------------------------------------------

    @Test
    void shouldOnlyHandlePrivatePlatformsThroughTheProductDefinitions() throws Exception {
        String own = products + "/platforms";
        createdId(own, new PlatformRequest("Stripe", null, DeploymentModel.SAAS, null, null, null, null, null, null,
                null));
        mvc.perform(get(own + "/definitions")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name", is("Stripe")));
        mvc.perform(get(own)).andExpect(jsonPath("$", hasSize(2)));

        validate(own, "[{\"name\":\"Shared cluster\",\"deploymentModel\":\"on-prem\"}]", null)
                .andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("is an organization platform")));
        apply(own, "[{\"name\":\"Brand new\",\"deploymentModel\":\"saas\"}]", null, null, null)
                .andExpect(jsonPath("$.items[0].action", is("create")));
        mvc.perform(get(orgPlatforms)).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get(own + "/" + sharedPlatformId + "/definition")).andExpect(status().isNotFound());
    }

    @Test
    void shouldNeverDeleteSharedPlatformsWhenSyncingPrivateOnes() throws Exception {
        String own = products + "/platforms";
        createdId(own, new PlatformRequest("Old private", null, DeploymentModel.SAAS, null, null, null, null, null,
                null, null));
        apply(own, "[{\"name\":\"New private\",\"deploymentModel\":\"saas\"}]", "sync", false, true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.action=='delete')].name", hasItem("Old private")))
                .andExpect(jsonPath("$.items[?(@.name=='Shared cluster')]", hasSize(0)));
        mvc.perform(get(own)).andExpect(jsonPath("$[*].name", hasItem("Shared cluster")))
                .andExpect(jsonPath("$[*].name", hasItem("New private")));
    }

    @Test
    void shouldEditAPrivatePlatformAsJsonAndRefuseDeletingOneThatRunsSystems() throws Exception {
        String own = products + "/platforms";
        long priv = createdId(own, new PlatformRequest("Box", null, DeploymentModel.SAAS, null, null, null, null, null,
                null, null));
        system(product, "Api", "application", null, priv);
        putJson(own + "/" + priv + "/definition", body("{\"name\":\"Box v2\",\"deploymentModel\":\"saas\"}", null, null,
                null)).andExpect(status().isOk());
        mvc.perform(get(own + "/" + priv)).andExpect(jsonPath("$.name", is("Box v2")));
        apply(own, "[{\"name\":\"Other\",\"deploymentModel\":\"saas\"}]", "sync", true, true)
                .andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("used by 1 system")));
    }

    // ---- systems ------------------------------------------------------------------------------------------------

    @Test
    void shouldViewSystemsAsJsonWithNamesInsteadOfIds() throws Exception {
        long env = environment(product, "production");
        long toolId = tool(product, "Splunk", "splunk", env, "https://splunk.example.com");
        createdId(products + "/systems", systemRequest("Payment API", sharedPlatformId, "application", toolId));
        JsonNode all = json(mvc.perform(get(products + "/systems/definitions")).andExpect(status().isOk()));
        assertThat(all).hasSize(1);
        JsonNode system = all.get(0);
        assertThat(system.has("id")).isFalse();
        assertThat(system.get("platform").asText()).isEqualTo("Shared cluster");
        assertThat(system.get("attributes").get(0).get("tool").asText()).isEqualTo("Splunk");
        assertThat(system.has("platformId")).isFalse();
        long id = idOf(products + "/systems", "Payment API");
        mvc.perform(get(products + "/systems/" + id + "/definition")).andExpect(jsonPath("$.name", is("Payment API")));
        mvc.perform(get(products + "/systems/99999/definition")).andExpect(status().isNotFound());
    }

    @Test
    void shouldReportEverySystemUnchangedWhenTheCurrentDefinitionComesBack() throws Exception {
        long env = environment(product, "production");
        long toolId = tool(product, "Splunk", "splunk", env, "https://splunk.example.com");
        createdId(products + "/systems", systemRequest("Payment API", sharedPlatformId, "application", toolId));
        createdId(products + "/systems", systemRequest("Orders DB", sharedPlatformId, "database", null));
        String current = mapper.writeValueAsString(json(mvc.perform(get(products + "/systems/definitions"))));
        validate(products + "/systems", current, null).andExpect(jsonPath("$.valid", is(true)))
                .andExpect(jsonPath("$.items[0].action", is("unchanged")))
                .andExpect(jsonPath("$.items[1].action", is("unchanged")));
    }

    @Test
    void shouldCreateAndUpdateSystemsByNameAndKeepTheOthersInMergeMode() throws Exception {
        long existing = system(product, "Payment API", "application", null, sharedPlatformId);
        system(product, "Untouched", "application", null, sharedPlatformId);
        String list = "[{\"name\":\"payment api\",\"type\":\"application\",\"platform\":\"Shared cluster\","
                + "\"description\":\"Cards\",\"metadata\":{\"owner\":\"Payments\"}},"
                + system("refund-svc", "Shared cluster") + "]";
        apply(products + "/systems", list, "merge", null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action", is("update")))
                .andExpect(jsonPath("$.items[1].action", is("create"))).andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(products + "/systems/" + existing)).andExpect(jsonPath("$.description", is("Cards")))
                .andExpect(jsonPath("$.metadata.owner", is("Payments")));
        mvc.perform(get(products + "/systems")).andExpect(jsonPath("$.content", hasSize(3)));
    }

    @Test
    void shouldSetSystemEnvironmentsAndExclusionsByName() throws Exception {
        long env = environment(product, "production");
        environment(product, "staging");
        long toolId = tool(product, "Splunk", "splunk", env, "https://splunk.example.com");
        apply(products + "/systems", "[{\"name\":\"Api\",\"type\":\"application\",\"platform\":\"Shared cluster\","
                + "\"environments\":[\"production\"],\"excludedTools\":[\"Splunk\"]}]", null, null, null)
                .andExpect(status().isOk());
        long id = idOf(products + "/systems", "Api");
        mvc.perform(get(products + "/systems/" + id)).andExpect(jsonPath("$.ownEnvironmentIds[0]", is((int) env)))
                .andExpect(jsonPath("$.excludedToolIds[0]", is((int) toolId)));
        mvc.perform(get(products + "/systems/" + id + "/definition")).andExpect(jsonPath("$.environments[0]", is("production")))
                .andExpect(jsonPath("$.excludedTools[0]", is("Splunk")));
    }

    @Test
    void shouldNameTheUnknownPlatformAndTheUnknownFieldOfASystem() throws Exception {
        validate(products + "/systems", "[{\"name\":\"x\",\"type\":\"application\",\"platform\":\"Nowhere\"}]", null)
                .andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("[0].platform")))
                .andExpect(jsonPath("$.errors[0]", containsString("Nowhere")));
        validate(products + "/systems", "[{\"name\":\"x\",\"type\":\"application\",\"platform\":\"Shared cluster\","
                + "\"colour\":\"red\"}]", null).andExpect(jsonPath("$.errors[0]", containsString("colour")));
        validate(products + "/systems", "[{\"type\":\"application\"}]", null)
                .andExpect(jsonPath("$.errors[0]", containsString("name")));
        apply(products + "/systems", "[{\"name\":\"x\",\"type\":\"application\",\"platform\":\"Nowhere\"}]", null,
                null, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].message", containsString("Nowhere")));
        mvc.perform(get(products + "/systems")).andExpect(jsonPath("$.content", hasSize(0)));
    }

    @Test
    void shouldEditOneSystemAsJsonRenamingItAndKeepingItsId() throws Exception {
        long id = system(product, "Payment API", "application", null, sharedPlatformId);
        String edited = "{\"name\":\"Payment API v2\",\"type\":\"application\",\"platform\":\"Shared cluster\","
                + "\"description\":\"Renamed\"}";
        postJson(products + "/systems/" + id + "/definition/validate", body(edited, null, null, null))
                .andExpect(jsonPath("$.valid", is(true))).andExpect(jsonPath("$.items[0].action", is("update")))
                .andExpect(jsonPath("$.items[0].changes", hasItem("name")));
        putJson(products + "/systems/" + id + "/definition", body(edited, null, null, null)).andExpect(status().isOk());
        mvc.perform(get(products + "/systems/" + id)).andExpect(jsonPath("$.name", is("Payment API v2")));
        mvc.perform(get(products + "/systems")).andExpect(jsonPath("$.content", hasSize(1)));
        putJson(products + "/systems/99999/definition", body(edited, null, null, null)).andExpect(status().isNotFound());
    }

    @Test
    void shouldDeleteTheSystemsASyncLeavesOutWhenNoWorkflowUsesThem() throws Exception {
        long api = system(product, "Api", "application", null, sharedPlatformId);
        long db = system(product, "Db", "database", null, sharedPlatformId);
        long loose = system(product, "Loose", "application", null, sharedPlatformId);
        workflowId(product, workflow("Flow", api, List.of(api, db), List.of(connection(api, db, true))));

        String apiAndDb = "[" + system("Api", "Shared cluster") + ",{\"name\":\"Db\",\"type\":\"database\","
                + "\"platform\":\"Shared cluster\"}]";
        apply(products + "/systems", apiAndDb, "sync", false, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.name=='Loose')].action", hasItem("delete")))
                .andExpect(jsonPath("$.applied", is(true)));
        mvc.perform(get(products + "/systems/" + loose)).andExpect(status().isNotFound());
        mvc.perform(get(products + "/systems/" + db)).andExpect(status().isOk());
    }

    @Test
    void shouldReportASystemThatAWorkflowUsesAsBlockingASync() throws Exception {
        long api = system(product, "Api", "application", null, sharedPlatformId);
        long db = system(product, "Db", "database", null, sharedPlatformId);
        workflowId(product, workflow("Flow", api, List.of(api, db), List.of(connection(api, db, true))));
        apply(products + "/systems", "[" + system("Api", "Shared cluster") + "]", "sync", true, true)
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("Db")))
                .andExpect(jsonPath("$.errors[0]", containsString("Flow")));
    }

    // ---- workflows ----------------------------------------------------------------------------------------------

    private static final String CREATE_PAYMENT = "{\"name\":\"Create Payment\",\"entryPoint\":{\"system\":\"Api\","
            + "\"method\":\"POST\",\"endpoint\":\"/payments\"},\"systems\":[\"Api\",\"Db\"],\"connections\":"
            + "[{\"from\":\"Api\",\"to\":\"Db\",\"protocol\":\"database_write\"}]}";

    private void twoSystems() throws Exception {
        system(product, "Api", "application", null, sharedPlatformId);
        system(product, "Db", "database", null, sharedPlatformId);
    }

    @Test
    void shouldCreateViewUpdateAndDeleteWorkflowsFromJson() throws Exception {
        twoSystems();
        apply(products + "/workflows", CREATE_PAYMENT, null, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action", is("create"))).andExpect(jsonPath("$.applied", is(true)));
        long id = idOf(products + "/workflows", "Create Payment");

        JsonNode definition = json(mvc.perform(get(products + "/workflows/" + id + "/definition")));
        assertThat(definition.has("id")).isFalse();
        assertThat(definition.get("entryPoint").get("system").asText()).isEqualTo("Api");
        assertThat(definition.get("systems")).extracting(JsonNode::asText).containsExactly("Api", "Db");
        assertThat(definition.get("connections").get(0).get("from").asText()).isEqualTo("Api");
        mvc.perform(get(products + "/workflows/definitions")).andExpect(jsonPath("$", hasSize(1)));

        String edited = mapper.writeValueAsString(((com.fasterxml.jackson.databind.node.ObjectNode) definition)
                .put("description", "Takes a card payment"));
        putJson(products + "/workflows/" + id + "/definition", body(edited, null, null, null))
                .andExpect(status().isOk());
        mvc.perform(get(products + "/workflows/" + id)).andExpect(jsonPath("$.description", is("Takes a card payment")));
        validate(products + "/workflows", "[" + edited + "]", null)
                .andExpect(jsonPath("$.items[0].action", is("unchanged")));

        mvc.perform(delete(products + "/workflows/" + id)).andExpect(status().isNoContent());
        mvc.perform(get(products + "/workflows/" + id + "/definition")).andExpect(status().isNotFound());
    }

    @Test
    void shouldKeepCallDetailsWhenAWorkflowRoundTripsThroughJson() throws Exception {
        twoSystems();
        String detailed = "{\"name\":\"Detailed\",\"entryPoint\":{\"system\":\"Api\",\"method\":\"GET\",\"endpoint\":\"/x\"},"
                + "\"systems\":[\"Api\",\"Db\"],\"connections\":[{\"from\":\"Api\",\"to\":\"Db\",\"protocol\":\"http\","
                + "\"label\":\"read\",\"correlationMapping\":{\"upstreamField\":\"orderId\",\"downstreamField\":\"ref\"}}],"
                + "\"tags\":[\"payments\"],\"metadata\":{\"owner\":\"team\"}}";
        apply(products + "/workflows", detailed, null, null, null).andExpect(status().isOk());
        long id = idOf(products + "/workflows", "Detailed");
        JsonNode back = json(mvc.perform(get(products + "/workflows/" + id + "/definition")));
        assertThat(back.get("connections").get(0).get("correlationMapping").get("upstreamField").asText()).isEqualTo("orderId");
        assertThat(back.get("tags").get(0).asText()).isEqualTo("payments");
        assertThat(back.get("metadata").get("owner").asText()).isEqualTo("team");
    }

    @Test
    void shouldApplyAndExportWorkflowsThatStartFromAScheduleOrAMessage() throws Exception {
        twoSystems();
        String list = "[{\"name\":\"Nightly\",\"entryPoint\":{\"system\":\"Api\",\"type\":\"schedule\","
                + "\"endpoint\":\"0 2 * * *\"},\"systems\":[\"Api\",\"Db\"],\"connections\":[{\"from\":\"Api\","
                + "\"to\":\"Db\",\"protocol\":\"cache_read\",\"label\":\"rates:*\"},{\"from\":\"Api\",\"to\":\"Db\","
                + "\"protocol\":\"file_write\",\"label\":\"/out/report.csv\"}]},"
                + "{\"name\":\"Consume\",\"entryPoint\":{\"system\":\"Api\",\"type\":\"message\",\"endpoint\":\"orders.v1\"},"
                + "\"systems\":[\"Api\"]}]";
        validate(products + "/workflows", list, null).andExpect(jsonPath("$.valid", is(true)));
        apply(products + "/workflows", list, "merge", null, null).andExpect(jsonPath("$.applied", is(true)));
        JsonNode back = json(mvc.perform(get(products + "/workflows/" + idOf(products + "/workflows", "Nightly")
                + "/definition")));
        assertThat(back.get("entryPoint").get("type").asText()).isEqualTo("schedule");
        assertThat(back.get("entryPoint").has("method")).isFalse();
        assertThat(back.get("connections").get(1).get("protocol").asText()).isEqualTo("file_write");
        validate(products + "/workflows", list.replace("\"type\":\"message\",", "\"type\":\"message\",\"method\":\"POST\","),
                null).andExpect(jsonPath("$.valid", is(false)));
        validate(products + "/workflows", "{\"name\":\"No method\",\"entryPoint\":{\"system\":\"Api\",\"endpoint\":\"/x\"},"
                + "\"systems\":[\"Api\"]}", null).andExpect(jsonPath("$.valid", is(false)));
    }

    @Test
    void shouldReportMissingSystemsAndRefuseUntilTheyAreToBeCreated() throws Exception {
        system(product, "Api", "application", null, sharedPlatformId);
        validate(products + "/workflows", CREATE_PAYMENT, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.valid", is(true))).andExpect(jsonPath("$.missingSystems[0]", is("Db")));
        apply(products + "/workflows", CREATE_PAYMENT, null, null, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("Db")));

        putJson(products + "/workflows/definitions", Map.of("content", CREATE_PAYMENT, "createMissingSystems", true,
                "platformId", sharedPlatformId)).andExpect(status().isOk()).andExpect(jsonPath("$.applied", is(true)));
        long db = idOf(products + "/systems", "Db");
        mvc.perform(get(products + "/systems/" + db)).andExpect(jsonPath("$.metadata.needsReview", is(true)))
                .andExpect(jsonPath("$.type", is("application")));
        mvc.perform(get(products + "/workflows")).andExpect(jsonPath("$.content", hasSize(1)));
    }

    @Test
    void shouldRequireAPlatformForTheSystemsItCreates() throws Exception {
        system(product, "Api", "application", null, sharedPlatformId);
        putJson(products + "/workflows/definitions", Map.of("content", CREATE_PAYMENT, "createMissingSystems", true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details[0].message", containsString("platform")));
    }

    @Test
    void shouldNameTheBadProtocolAndTheEntrySystemOfAWorkflow() throws Exception {
        twoSystems();
        validate(products + "/workflows", CREATE_PAYMENT.replace("database_write", "carrier-pigeon"), null)
                .andExpect(jsonPath("$.valid", is(false)))
                .andExpect(jsonPath("$.errors[0]", containsString("[0].connections[0].protocol")));
        validate(products + "/workflows", CREATE_PAYMENT.replace("\"system\":\"Api\"", "\"system\":\"Db\"")
                .replace("[\"Api\",\"Db\"]", "[\"Api\"]"), null).andExpect(jsonPath("$.valid", is(false)));
        mvc.perform(get(products + "/workflows")).andExpect(jsonPath("$.content", hasSize(0)));
    }

    @Test
    void shouldDeleteTheWorkflowsASyncLeavesOut() throws Exception {
        twoSystems();
        apply(products + "/workflows", CREATE_PAYMENT, null, null, null).andExpect(status().isOk());
        String other = CREATE_PAYMENT.replace("Create Payment", "Refund");
        apply(products + "/workflows", other, "sync", true, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.action=='delete')].name", hasItem("Create Payment")))
                .andExpect(jsonPath("$.items[?(@.action=='create')].name", hasItem("Refund")));
        apply(products + "/workflows", other, "sync", false, true).andExpect(status().isOk());
        mvc.perform(get(products + "/workflows")).andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].name", is("Refund")));
        mvc.perform(get(products + "/systems")).andExpect(jsonPath("$.content", hasSize(2)));
    }

    // ---- scope errors -------------------------------------------------------------------------------------------

    @Test
    void shouldAnswer404ForAnUnknownProductOrOrganization() throws Exception {
        mvc.perform(get("/api/v1/products/99999/systems/definitions")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/organizations/99999/platforms/definitions")).andExpect(status().isNotFound());
        postJson("/api/v1/products/99999/workflows/definitions/validate", body("[]", null, null, null))
                .andExpect(status().isNotFound());
        mvc.perform(post(products + "/systems/definitions/validate").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
    }
}
