package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolVendor;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Paging parameters are optional on every GET collection endpoint and documented as separate query parameters. */
class PaginationIT extends AbstractApiIT {

    private long productId;
    private long env;
    private String root;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        env = environment(productId, "production");
        long tool = tool(productId, "Splunk", ToolVendor.SPLUNK, env, "https://splunk.example.com");
        long a = system(productId, "Api", SystemType.MICROSERVICE, tool, env);
        long b = system(productId, "Db", SystemType.DATABASE, tool, env);
        workflowId(productId, workflow("Flow", a, List.of(a, b), List.of()));
        dashboardLink(productId, a, env, null, "Board", "https://grafana.example.com/d/1");
        root = "/api/v1/products/" + productId;
    }

    @Test
    void shouldServeEveryCollectionEndpointWithoutAnyPagingParameters() throws Exception {
        mvc.perform(get("/api/v1/products")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get(root + "/systems")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2))).andExpect(jsonPath("$.size", is(20)));
        mvc.perform(get(root + "/workflows")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.totalPages", is(1)));
        mvc.perform(get(root + "/environments")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get(root + "/tools")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get(root + "/dashboard-links")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldDefaultToNameOrderWhenNoSortIsGiven() throws Exception {
        mvc.perform(get(root + "/systems")).andExpect(jsonPath("$.content[0].name", is("Api")))
                .andExpect(jsonPath("$.content[1].name", is("Db")));
        mvc.perform(get(root + "/systems").param("sort", "name,desc"))
                .andExpect(jsonPath("$.content[0].name", is("Db")));
    }

    @Test
    void shouldAcceptEachPagingParameterOnItsOwn() throws Exception {
        mvc.perform(get(root + "/systems").param("size", "1")).andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalPages", is(2)));
        mvc.perform(get(root + "/systems").param("page", "1")).andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.number", is(1)));
        mvc.perform(get(root + "/systems").param("sort", "createdAt")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)));
        mvc.perform(get(root + "/workflows").param("size", "1")).andExpect(jsonPath("$.content", hasSize(1)));
    }

    @Test
    void shouldFallBackToDefaultsForBlankOrNonPositivePagingValues() throws Exception {
        mvc.perform(get(root + "/systems").param("size", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.size", is(20)));
        mvc.perform(get(root + "/systems").param("size", "0")).andExpect(status().isOk())
                .andExpect(jsonPath("$.size", is(20)));
        mvc.perform(get(root + "/systems").param("page", "-3")).andExpect(status().isOk())
                .andExpect(jsonPath("$.number", is(0)));
    }

    @Test
    void shouldDocumentPagingAsSeparateOptionalQueryParametersInOpenApi() throws Exception {
        JsonNode docs = json(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        List<String> paged = new ArrayList<>(List.of("/api/v1/products/{productId}/systems",
                "/api/v1/products/{productId}/workflows"));
        for (String path : paged) {
            JsonNode parameters = docs.get("paths").get(path).get("get").get("parameters");
            Set<String> names = new java.util.HashSet<>();
            for (JsonNode p : parameters) {
                names.add(p.get("name").asText());
                if (Set.of("page", "size", "sort").contains(p.get("name").asText())) {
                    assertThat(p.path("required").asBoolean(false)).as(path + " " + p).isFalse();
                    assertThat(p.get("in").asText()).isEqualTo("query");
                }
            }
            assertThat(names).as(path).contains("page", "size", "sort").doesNotContain("pageable");
        }
    }

    @Test
    void shouldListProductsInNameOrderWithoutPagingParameters() throws Exception {
        product("Alpha");
        product("Zulu");
        mvc.perform(get("/api/v1/products")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].name", is("Alpha")))
                .andExpect(jsonPath("$[1].name", is("Flowark")))
                .andExpect(jsonPath("$[2].name", is("Zulu")));
        JsonNode docs = json(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        assertThat(docs.get("paths").get("/api/v1/products").get("get").has("parameters")).isFalse();
    }
}
