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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.config.doc.ApiExamples;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Rollback behaviour needs real transactions, so this suite does not wrap tests in one (unlike the others) and
 * removes its own data afterwards.
 */
@SpringBootTest(properties = "flowark.seed.enabled=false")
@AutoConfigureMockMvc
class ConfigurationAtomicityIT {

    private static final String WORKFLOW_DOC = """
            {
              "version": "flowark/v1",
              "product": "Atomic Product",
              "environments": [ { "name": "dev" } ],
              "platforms": [ { "name": "Hosts", "deploymentModel": "on-prem" } ],
              "systems": [
                { "name": "Gateway", "type": "application", "platform": "Hosts" },
                { "name": "Orders DB", "type": "database", "platform": "Hosts" }
              ],
              "workflows": [
                {
                  "name": "Create Order",
                  "entryPoint": { "system": "Gateway", "method": "POST", "endpoint": "/orders" },
                  "systems": ["Gateway", "Orders DB"],
                  "connections": [ { "from": "Gateway", "to": "Orders DB", "protocol": "database_write" } ]
                }
              ]
            }""";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long productId;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        String body = mapper.writeValueAsString(java.util.Map.of("name", "Atomic Product"));
        productId = mapper.readTree(mvc.perform(post("/api/v1/products").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .get("id").asLong();
        base = "/api/v1/products/" + productId;
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from connections");
        jdbc.update("delete from workflow_tags");
        jdbc.update("delete from workflow_systems");
        jdbc.update("delete from workflows");
        jdbc.update("delete from systems");
        jdbc.update("delete from product_platforms");
        jdbc.update("delete from platforms");
        jdbc.update("delete from product_environments");
        jdbc.update("delete from product_tools");
        jdbc.update("delete from tool_environments");
        jdbc.update("delete from tools");
        jdbc.update("delete from environments");
        jdbc.update("delete from product_settings");
        jdbc.update("delete from products");
        jdbc.update("delete from organizations");
    }

    private ResultActions putDoc(String query, String body) throws Exception {
        return mvc.perform(put(base + "/configuration" + query).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions validateDoc(String query, String body) throws Exception {
        return mvc.perform(post(base + "/configuration/validate" + query).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private JsonNode plan(ResultActions result) throws Exception {
        return mapper.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static long count(JsonNode plan, String action) {
        long n = 0;
        for (JsonNode c : plan.get("changes")) {
            n += action.equals(c.get("action").asText()) ? 1 : 0;
        }
        return n;
    }

    private void assertCounts(int environments, int platforms, int systems) throws Exception {
        mvc.perform(get(base + "/environments")).andExpect(jsonPath("$", hasSize(environments)));
        mvc.perform(get(base + "/platforms")).andExpect(jsonPath("$", hasSize(platforms)));
        mvc.perform(get(base + "/systems")).andExpect(jsonPath("$.totalElements", is(systems)));
    }

    @Test
    void shouldWriteNothingOnADryRun() throws Exception {
        JsonNode plan = plan(putDoc("?dryRun=true", ApiExamples.CONFIGURATION));
        assertThat(plan.get("valid").asBoolean()).isTrue();
        assertThat(plan.get("dryRun").asBoolean()).isTrue();
        assertThat(plan.get("applied").asBoolean()).isFalse();
        assertThat(count(plan, "create")).isEqualTo(5);
        assertCounts(0, 0, 0);
    }

    @Test
    void shouldValidateWithoutWritingAndLeaveItemsTheDocumentDoesNotListAlone() throws Exception {
        mvc.perform(post(base + "/environments").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"legacy\"}")).andExpect(status().isCreated());
        JsonNode plan = plan(validateDoc("", ApiExamples.CONFIGURATION));
        assertThat(plan.get("valid").asBoolean()).isTrue();
        assertThat(plan.get("applied").asBoolean()).isFalse();
        assertCounts(1, 0, 0);
        plan(putDoc("", ApiExamples.CONFIGURATION));
        assertCounts(3, 1, 1);
    }

    @Test
    void shouldApplyEverythingOrNothing() throws Exception {
        String doc = ApiExamples.CONFIGURATION.replace("\"platform\": \"Azure AKS cluster\"",
                "\"platform\": \"Nowhere\"");
        putDoc("", doc).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field", is("/systems/0/platform")));
        assertCounts(0, 0, 0);
    }

    @Test
    void shouldDeleteWhatTheDocumentLeavesOutInSyncModeWithPrune() throws Exception {
        plan(putDoc("", WORKFLOW_DOC));
        plan(putDoc("", ApiExamples.CONFIGURATION));
        assertCounts(2, 2, 3);
        String reduced = "{\"version\":\"flowark/v1\",\"product\":\"Atomic Product\","
                + "\"environments\":[{\"name\":\"dev\"}]}";
        JsonNode preview = plan(validateDoc("?mode=sync", reduced));
        assertThat(count(preview, "delete")).isGreaterThan(3);
        assertCounts(2, 2, 3);

        JsonNode applied = plan(putDoc("?mode=sync&prune=true", reduced));
        assertThat(applied.get("applied").asBoolean()).isTrue();
        assertCounts(1, 0, 0);
        mvc.perform(get(base + "/workflows")).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base + "/tools")).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void shouldRefuseToDeleteItemsThatAreStillInUseAndChangeNothing() throws Exception {
        plan(putDoc("", ApiExamples.CONFIGURATION));
        String keepsToolInUse = "{\"version\":\"flowark/v1\",\"product\":\"Atomic Product\","
                + "\"environments\":[{\"name\":\"dev\"},{\"name\":\"production\",\"multiRegion\":true}],"
                + "\"platforms\":[{\"name\":\"Azure AKS cluster\",\"deploymentModel\":\"cloud\",\"provider\":\"azure\","
                + "\"attributes\":[{\"tool\":\"Splunk\"}]}]}";
        putDoc("?mode=sync&prune=true", keepsToolInUse).andExpect(status().isBadRequest());
        mvc.perform(get(base + "/tools")).andExpect(jsonPath("$", hasSize(1)));
        assertCounts(2, 1, 1);
    }
}
