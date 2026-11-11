package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * Dry runs, validation and refused applies must leave the data exactly as it was. That needs real transactions, so
 * this suite does not wrap tests in one and removes its own data afterwards (see ConfigurationAtomicityIT).
 */
@SpringBootTest(properties = "flowark.seed.enabled=false")
@AutoConfigureMockMvc
class DefinitionAtomicityIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long org;
    private long product;
    private long platform;
    private String products;
    private String orgPlatforms;

    private long create(String url, Object body) throws Exception {
        String content = mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return mapper.readTree(content).get("id").asLong();
    }

    @BeforeEach
    void setUp() throws Exception {
        org = create("/api/v1/organizations", Map.of("name", "Atomic Org"));
        product = create("/api/v1/products", Map.of("name", "Atomic", "organizationId", org));
        products = "/api/v1/products/" + product;
        orgPlatforms = "/api/v1/organizations/" + org + "/platforms";
        platform = create(orgPlatforms, Map.of("name", "Hosts", "deploymentModel", "on-prem"));
        mvc.perform(put(products + "/scope/platforms/" + platform)).andExpect(status().isOk());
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

    private ResultActions apply(String url, String content, String mode, Boolean dryRun, Boolean prune) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        body.put("mode", mode);
        body.put("dryRun", dryRun);
        body.put("prune", prune);
        return mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private int count(String table) {
        return switch (table) {
            case "systems" -> rows("select count(*) from systems");
            case "workflows" -> rows("select count(*) from workflows");
            default -> rows("select count(*) from platforms");
        };
    }

    private int rows(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    private static final String SYSTEM = "{\"name\":\"Api\",\"type\":\"application\",\"platform\":\"Hosts\"}";
    private static final String WORKFLOW = "{\"name\":\"Flow\",\"entryPoint\":{\"system\":\"Api\",\"method\":\"POST\","
            + "\"endpoint\":\"/x\"},\"systems\":[\"Api\",\"Db\"],\"connections\":[{\"from\":\"Api\",\"to\":\"Db\","
            + "\"protocol\":\"database_write\"}]}";

    private static final String WORKFLOW_ONE = "{\"name\":\"Solo\",\"entryPoint\":{\"system\":\"Api\",\"method\":\"GET\","
            + "\"endpoint\":\"/x\"},\"systems\":[\"Api\"]}";

    @Test
    void shouldWriteNothingOnADryRunOfEachKind() throws Exception {
        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "merge", true, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action", is("create"))).andExpect(jsonPath("$.dryRun", is(true)))
                .andExpect(jsonPath("$.applied", is(false)));
        assertThat(count("systems")).isZero();

        apply(products + "/platforms/definitions", "[{\"name\":\"Mine\",\"deploymentModel\":\"saas\"}]", "merge", true, null)
                .andExpect(jsonPath("$.items[0].action", is("create")));
        apply(orgPlatforms + "/definitions", "[{\"name\":\"Org one\",\"deploymentModel\":\"saas\"}]", "merge", true, null)
                .andExpect(jsonPath("$.items[0].action", is("create")));
        assertThat(count("platforms")).isEqualTo(1);

        apply(products + "/workflows/definitions", "[" + WORKFLOW_ONE + "]", "merge", true, null).andExpect(status().isOk());
        assertThat(count("workflows")).isZero();
    }

    @Test
    void shouldWriteNothingWhenValidating() throws Exception {
        mvc.perform(post(products + "/systems/definitions/validate").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("content", "[" + SYSTEM + "]"))))
                .andExpect(jsonPath("$.items[0].action", is("create")));
        assertThat(count("systems")).isZero();
    }

    @Test
    void shouldChangeNothingWhenOneSystemOfTheListIsInvalid() throws Exception {
        String list = "[" + SYSTEM + ",{\"name\":\"Bad\",\"type\":\"application\",\"platform\":\"Nowhere\"}]";
        apply(products + "/systems/definitions", list, "merge", false, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].message", containsString("Nowhere")));
        assertThat(count("systems")).isZero();
    }

    @Test
    void shouldRefuseASyncWithoutPruneAndDeleteNothing() throws Exception {
        apply(products + "/systems/definitions", "[" + SYSTEM + ",{\"name\":\"Old\",\"type\":\"application\","
                + "\"platform\":\"Hosts\"}]", "merge", false, null).andExpect(status().isOk());
        assertThat(count("systems")).isEqualTo(2);
        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "sync", false, false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("prune")));
        assertThat(count("systems")).isEqualTo(2);
        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "sync", true, true)
                .andExpect(jsonPath("$.items[?(@.name=='Old')].action", hasItem("delete")));
        assertThat(count("systems")).isEqualTo(2);
        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "sync", false, true).andExpect(status().isOk());
        assertThat(count("systems")).isEqualTo(1);
    }

    @Test
    void shouldKeepEverySystemWhenASyncIsBlockedByAWorkflow() throws Exception {
        apply(products + "/systems/definitions", "[" + SYSTEM + ",{\"name\":\"Db\",\"type\":\"database\","
                + "\"platform\":\"Hosts\"},{\"name\":\"Loose\",\"type\":\"application\",\"platform\":\"Hosts\"}]",
                "merge", false, null).andExpect(status().isOk());
        apply(products + "/workflows/definitions", "[" + WORKFLOW + "]", "merge", false, null).andExpect(status().isOk());

        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "sync", false, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].message", containsString("Flow")));
        // Loose is not used by a workflow, but nothing is deleted when anything in the sync is refused
        assertThat(count("systems")).isEqualTo(3);
    }

    @Test
    void shouldCreateNoSystemWhenAWorkflowStillLacksOnes() throws Exception {
        apply(products + "/systems/definitions", "[" + SYSTEM + "]", "merge", false, null).andExpect(status().isOk());
        apply(products + "/workflows/definitions", "[" + WORKFLOW + "]", "merge", false, null)
                .andExpect(status().isConflict());
        assertThat(count("systems")).isEqualTo(1);
        assertThat(count("workflows")).isZero();
    }

    @Test
    void shouldKeepEveryPlatformWhenAnOrganizationSyncIsBlocked() throws Exception {
        long other = create(orgPlatforms, Map.of("name", "Other", "deploymentModel", "saas"));
        apply(orgPlatforms + "/definitions", "[{\"name\":\"Other\",\"deploymentModel\":\"saas\"}]", "sync", false, true)
                .andExpect(status().isBadRequest());
        assertThat(count("platforms")).isEqualTo(2);
        assertThat(other).isPositive();
        JsonNode list = mapper.readTree(mvc.perform(get(orgPlatforms)).andReturn().getResponse().getContentAsString());
        assertThat(list).hasSize(2);
    }
}
