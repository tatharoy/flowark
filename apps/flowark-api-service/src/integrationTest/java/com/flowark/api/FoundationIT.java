package com.flowark.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.product.ProductRequest;
import org.junit.jupiter.api.Test;

class FoundationIT extends AbstractApiIT {

    @Test
    void shouldCreateAProductInAiAssistedModeAndReadIt() throws Exception {
        long id = product("Payments");
        mvc.perform(get("/api/v1/products/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Payments")))
                .andExpect(jsonPath("$.setupCompleted", is(false)))
                .andExpect(jsonPath("$.investigationModeDefault", is("ai_assisted")));
    }

    @Test
    void shouldRejectBlankProductNameWithErrorEnvelope() throws Exception {
        postJson("/api/v1/products", productRequest(" "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", is("Validation failed")))
                .andExpect(jsonPath("$.details[0].field", is("name")));
    }

    @Test
    void shouldRejectDuplicateProductNameCaseInsensitively() throws Exception {
        product("Payments");
        postJson("/api/v1/products", productRequest("payments"))
                .andExpect(status().isConflict());
    }

    @Test
    void shouldReturn404ForUnknownProductAndNestedResources() throws Exception {
        mvc.perform(get("/api/v1/products/999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)));
        mvc.perform(get("/api/v1/products/999/systems")).andExpect(status().isNotFound());
    }

    @Test
    void shouldStripHtmlFromProductNames() throws Exception {
        long id = createdId("/api/v1/products", new ProductRequest("<b>Pay</b>ments", "<script>x</script>desc",
                null, null, null, null, null, null));
        mvc.perform(get("/api/v1/products/" + id))
                .andExpect(jsonPath("$.name", is("Payments")))
                .andExpect(jsonPath("$.description", is("xdesc")));
    }

    @Test
    void shouldManageEnvironments() throws Exception {
        long productId = product("P");
        long envId = environment(productId, "production");
        postJson("/api/v1/products/" + productId + "/environments",
                new com.flowark.model.environment.EnvironmentRequest("PRODUCTION", null, false, null, null))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/products/" + productId + "/environments"))
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(delete("/api/v1/products/" + productId + "/environments/" + envId))
                .andExpect(status().isNoContent());
    }

    @Test
    void shouldListEnvironmentsInCreationOrder() throws Exception {
        long productId = product("P");
        environment(productId, "staging");
        environment(productId, "dev");
        environment(productId, "production");
        mvc.perform(get("/api/v1/products/" + productId + "/environments"))
                .andExpect(jsonPath("$[0].name", is("staging")))
                .andExpect(jsonPath("$[1].name", is("dev")))
                .andExpect(jsonPath("$[2].name", is("production")))
                .andExpect(jsonPath("$[0].sortOrder").doesNotExist());
    }

    @Test
    void shouldNotExposeIdentifierFieldOrLogIndexDefaultsOnTools() throws Exception {
        long productId = product("P");
        long envId = environment(productId, "production");
        long toolId = tool(productId, "Splunk", "splunk", envId, "https://splunk.example.com");
        mvc.perform(get("/api/v1/products/" + productId + "/tools/" + toolId))
                .andExpect(jsonPath("$.defaultIdentifierField").doesNotExist())
                .andExpect(jsonPath("$.defaultLogIndex").doesNotExist());
    }

    @Test
    void shouldBlockDeletingEnvironmentUsedBySystem() throws Exception {
        long productId = product("P");
        long envId = environment(productId, "production");
        systemInEnv(productId, "Api", "application", null, envId);
        mvc.perform(delete("/api/v1/products/" + productId + "/environments/" + envId))
                .andExpect(status().isConflict());
    }

    @Test
    void shouldCreateToolWithEnvironmentBaseUrlsAndRejectBadUrl() throws Exception {
        long productId = product("P");
        long envId = environment(productId, "production");
        long toolId = tool(productId, "Splunk", "splunk", envId, "https://splunk.example.com");
        mvc.perform(get("/api/v1/products/" + productId + "/tools/" + toolId))
                .andExpect(jsonPath("$.vendor", is("splunk")))
                .andExpect(jsonPath("$.environments[0].baseUrl", is("https://splunk.example.com")));
        postJson("/api/v1/products/" + productId + "/tools", new com.flowark.model.tool.ToolRequest("Bad",
                com.flowark.model.enums.ToolCategory.APM, "datadog", null, null, null, null, null,
                java.util.List.of(new com.flowark.model.tool.ToolEnvironmentDto(envId, "javascript:alert(1)")), null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldBlockDeletingToolUsedBySystem() throws Exception {
        long productId = product("P");
        long envId = environment(productId, "production");
        long toolId = tool(productId, "Splunk", "splunk", envId, "https://splunk.example.com");
        systemInEnv(productId, "Api", "application", toolId, envId);
        mvc.perform(delete("/api/v1/products/" + productId + "/tools/" + toolId)).andExpect(status().isConflict());
    }

    @Test
    void shouldNotLeakResourcesAcrossProducts() throws Exception {
        long first = product("First");
        long second = product("Second");
        long envId = environment(first, "production");
        mvc.perform(get("/api/v1/products/" + second + "/environments/" + envId)).andExpect(status().isNotFound());
    }

    @Test
    void shouldExposeHealthAndOpenApi() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status", is("UP")));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }
}
