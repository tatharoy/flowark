package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.definition.DefinitionSchemaValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class ConfigurationIT extends AbstractApiIT {

    private static final String WORKFLOW_DOC = """
            {
              "version": "flowark/v1",
              "product": "Payments Platform",
              "environments": [ { "name": "dev" } ],
              "tools": [ { "name": "Splunk", "vendor": "splunk", "category": "logging",
                           "urls": [ { "environment": "dev", "baseUrl": "https://splunk-dev.example.com" } ] } ],
              "platforms": [ { "name": "Hosts", "deploymentModel": "on-prem" } ],
              "systems": [
                { "name": "Gateway", "type": "application", "platform": "Hosts" },
                { "name": "Orders DB", "type": "database", "platform": "Hosts" }
              ],
              "workflows": [
                {
                  "name": "Create Order",
                  "tags": ["orders"],
                  "entryPoint": { "system": "Gateway", "method": "POST", "endpoint": "/orders" },
                  "systems": ["Gateway", "Orders DB"],
                  "connections": [ { "from": "Gateway", "to": "Orders DB", "protocol": "database_write",
                                     "correlationMapping": { "upstreamField": "orderId", "downstreamField": "id" } } ]
                }
              ]
            }""";

    @Autowired
    private DefinitionSchemaValidator schema;

    private long productId;
    private String url;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Payments Platform");
        url = "/api/v1/products/" + productId + "/configuration";
    }

    private ResultActions putDoc(String path, String body) throws Exception {
        return mvc.perform(put(url + path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions validateDoc(String path, String body) throws Exception {
        return mvc.perform(post(url + "/validate" + path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode export() throws Exception {
        return json(mvc.perform(get(url)).andExpect(status().isOk()));
    }

    private static long count(JsonNode plan, String action) {
        long n = 0;
        for (JsonNode c : plan.get("changes")) {
            n += action.equals(c.get("action").asText()) ? 1 : 0;
        }
        return n;
    }

    @Test
    void shouldExportAnEmptyProductAsAValidMinimalDocument() throws Exception {
        JsonNode doc = export();
        assertThat(doc.get("version").asText()).isEqualTo("flowark/v1");
        assertThat(doc.get("product").asText()).isEqualTo("Payments Platform");
        assertThat(doc.get("id").asLong()).isEqualTo(productId);
        assertThat(doc.has("systems")).isFalse();
        assertThat(schema.validate(doc)).isEmpty();
    }

    @Test
    void shouldCreateEverythingTheDocumentListsAndResolveNamesToIds() throws Exception {
        JsonNode plan = json(putDoc("", ApiExamples.CONFIGURATION).andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isTrue();
        assertThat(plan.get("applied").asBoolean()).isTrue();
        assertThat(count(plan, "create")).isEqualTo(5);

        String base = "/api/v1/products/" + productId;
        mvc.perform(get(base + "/environments")).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[1].multiRegion", is(true)));
        mvc.perform(get(base + "/tools")).andExpect(jsonPath("$[0].environments", hasSize(2)));
        mvc.perform(get(base + "/platforms")).andExpect(jsonPath("$[0].locations", hasSize(2)))
                .andExpect(jsonPath("$[0].locations[0].default", is(true)))
                .andExpect(jsonPath("$[0].attributes[0].fields[0].environmentId").isNumber());
        mvc.perform(get(base + "/systems")).andExpect(jsonPath("$.content[0].platformName", is("Azure AKS cluster")))
                .andExpect(jsonPath("$.content[0].attributes[0].toolId").isNumber())
                .andExpect(jsonPath("$.content[0].metadata.identifierField", is("orderId")));
        mvc.perform(get(base)).andExpect(jsonPath("$.defaultToolId").isNumber());
    }

    @Test
    void shouldChangeNothingWhenTheSameDocumentIsAppliedAgain() throws Exception {
        putDoc("", ApiExamples.CONFIGURATION).andExpect(status().isOk());
        JsonNode again = json(putDoc("", ApiExamples.CONFIGURATION).andExpect(status().isOk()));
        assertThat(count(again, "create")).isZero();
        assertThat(count(again, "update")).isZero();
        assertThat(count(again, "unchanged")).isEqualTo(6);
    }

    @Test
    void shouldRoundTripTheExportedDocument() throws Exception {
        putDoc("", WORKFLOW_DOC).andExpect(status().isOk());
        putDoc("", ApiExamples.CONFIGURATION).andExpect(status().isOk());
        JsonNode exported = export();
        assertThat(schema.validate(exported)).isEmpty();
        assertThat(exported.get("workflows")).hasSize(1);
        assertThat(exported.get("workflows").get(0).get("entryPoint").get("system").isNumber()).isTrue();

        JsonNode plan = json(putDoc("", exported.toString()).andExpect(status().isOk()));
        assertThat(count(plan, "create")).isZero();
        assertThat(count(plan, "update")).isZero();
        assertThat(plan.get("applied").asBoolean()).isTrue();
        assertThat(export()).isEqualTo(exported);
    }

    @Test
    void shouldCreateWorkflowsWithConnectionsReferencedByName() throws Exception {
        json(putDoc("", WORKFLOW_DOC).andExpect(status().isOk()));
        mvc.perform(get("/api/v1/products/" + productId + "/workflows")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].entrySystemName", is("Gateway")));
        JsonNode workflow = export().get("workflows").get(0);
        assertThat(workflow.get("connections").get(0).get("protocol").asText()).isEqualTo("database_write");
        assertThat(workflow.get("connections").get(0).get("correlationMapping").get("upstreamField").asText())
                .isEqualTo("orderId");
    }

    @Test
    void shouldReportUnknownReferencesWithPointersAndSuggestions() throws Exception {
        String doc = ApiExamples.CONFIGURATION.replace("\"platform\": \"Azure AKS cluster\"",
                "\"platform\": \"Azure AKS clustr\"");
        JsonNode plan = json(validateDoc("", doc).andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isFalse();
        JsonNode error = plan.get("errors").get(0);
        assertThat(error.get("pointer").asText()).isEqualTo("/systems/0/platform");
        assertThat(error.get("message").asText()).contains("unknown platform 'Azure AKS clustr'");
        assertThat(error.get("suggestion").asText()).contains("Azure AKS cluster");
    }

    @Test
    void shouldPointAtAnUnknownToolInsideAnAttributeEntry() throws Exception {
        String doc = ApiExamples.CONFIGURATION.replace("\"tool\": \"Splunk\"", "\"tool\": \"Splank\"");
        JsonNode plan = json(validateDoc("", doc).andExpect(status().isOk()));
        JsonNode error = plan.get("errors").get(0);
        assertThat(error.get("pointer").asText()).isEqualTo("/systems/0/attributes/0");
        assertThat(error.get("suggestion").asText()).contains("Splunk");
    }

    @Test
    void shouldRejectStructuralMistakesWithTheirJsonPointer() throws Exception {
        String doc = "{\"version\":\"flowark/v1\",\"product\":\"P\",\"environments\":[{\"name\":\"x\",\"env \":1}]}";
        JsonNode plan = json(validateDoc("", doc).andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isFalse();
        assertThat(plan.get("errors").get(0).get("pointer").asText()).startsWith("/environments/0");
        JsonNode bad = json(validateDoc("", "{\"version\":\"flowark/v2\",\"product\":\"P\"}").andExpect(status().isOk()));
        assertThat(bad.get("errors").get(0).get("pointer").asText()).isEqualTo("/version");
    }

    @Test
    void shouldReportDocumentsThatAreNotJson() throws Exception {
        JsonNode plan = json(validateDoc("", "{ nope").andExpect(status().isOk()));
        assertThat(plan.get("valid").asBoolean()).isFalse();
        assertThat(plan.get("errors").get(0).get("message").asText()).contains("not valid JSON");
    }

    @Test
    void shouldAcceptCommentsAndTrailingCommas() throws Exception {
        String doc = "// my product\n{\"version\": \"flowark/v1\", \"product\": \"Payments Platform\",\n"
                + "\"environments\": [ {\"name\": \"dev\"}, ], /* more later */ }";
        json(putDoc("", doc).andExpect(status().isOk()));
        mvc.perform(get("/api/v1/products/" + productId + "/environments")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldMatchByIdAndRenameWhileKeepingTheItem() throws Exception {
        putDoc("", ApiExamples.CONFIGURATION).andExpect(status().isOk());
        ObjectNode exported = (ObjectNode) export();
        ((ObjectNode) exported.get("systems").get(0)).put("name", "Payment API v2");
        JsonNode plan = json(putDoc("", exported.toString()).andExpect(status().isOk()));
        assertThat(count(plan, "update")).isEqualTo(1);
        assertThat(count(plan, "create")).isZero();
        mvc.perform(get("/api/v1/products/" + productId + "/systems")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Payment API v2")));
    }

    @Test
    void shouldRequirePruneForSyncAndRejectItForMerge() throws Exception {
        putDoc("?mode=sync", ApiExamples.CONFIGURATION).andExpect(status().isBadRequest());
        putDoc("?mode=merge&prune=true", ApiExamples.CONFIGURATION).andExpect(status().isBadRequest());
        putDoc("?mode=bogus", ApiExamples.CONFIGURATION).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectADocumentForAnotherProduct() throws Exception {
        long other = product("Other");
        String doc = "{\"version\":\"flowark/v1\",\"id\":" + other + ",\"product\":\"Payments Platform\"}";
        JsonNode plan = json(validateDoc("", doc).andExpect(status().isOk()));
        assertThat(plan.get("errors").get(0).get("pointer").asText()).isEqualTo("/id");
    }

    @Test
    void shouldWarnWhenAProductIsRenamedOrASystemCannotBeLinked() throws Exception {
        String doc = "{\"version\":\"flowark/v1\",\"product\":\"Renamed\",\"platforms\":[{\"name\":\"P\","
                + "\"deploymentModel\":\"saas\"}],\"systems\":[{\"name\":\"S\",\"type\":\"application\","
                + "\"platform\":\"P\"}]}";
        JsonNode plan = json(putDoc("", doc).andExpect(status().isOk()));
        assertThat(plan.get("warnings").toString()).contains("renamed").contains("cannot be linked");
    }

    @Test
    void shouldReturn404ForAnUnknownProduct() throws Exception {
        mvc.perform(get("/api/v1/products/99999/configuration")).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/products/99999/configuration").contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isNotFound());
    }
}
