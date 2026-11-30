package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.organization.OrganizationRequest;
import com.flowark.model.organization.ScopeItemRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Organizations owning environments and tools shared by several products (the multi-tenant model). */
class OrganizationIT extends AbstractApiIT {

    @Test
    void shouldCreateReadUpdateAndRejectDuplicateOrganizationNames() throws Exception {
        long orgId = organization("Acme Corp");
        mvc.perform(get("/api/v1/organizations/" + orgId))
                .andExpect(jsonPath("$.name", is("Acme Corp")))
                .andExpect(jsonPath("$.productCount", is(0)));
        postJson("/api/v1/organizations", new OrganizationRequest("acme corp", null, null))
                .andExpect(status().isConflict());
        putJson("/api/v1/organizations/" + orgId, new OrganizationRequest("Acme Corporation", "renamed", null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name", is("Acme Corporation")));
    }

    @Test
    void shouldLetTwoProductsOfOneOrganizationShareAnEnvironmentAndATool() throws Exception {
        long orgId = organization("Shared Org");
        long first = createdId("/api/v1/products", new ProductRequest("First", null, null, null, null, null, null,
                null, orgId));
        long second = createdId("/api/v1/products", new ProductRequest("Second", null, null, null, null, null, null,
                null, orgId));

        long prodEnv = createdId("/api/v1/products/" + first + "/environments",
                new EnvironmentRequest("production", null, false, null, null));
        long toolId = createdId("/api/v1/products/" + first + "/tools",
                new ToolRequest("Splunk", ToolCategory.LOGGING, "splunk", null, null, null, null, null,
                        List.of(new ToolEnvironmentDto(prodEnv, "https://splunk.example.com")), null));

        // Second product starts using the same organization environment and tool: no new rows are created.
        JsonNode scope = json(putJson("/api/v1/products/" + second + "/scope/environments/" + prodEnv, null)
                .andExpect(status().isOk()));
        assertThat(scopeItem(scope.get("environments"), prodEnv).get("used").asBoolean()).isTrue();
        putJson("/api/v1/products/" + second + "/scope/tools/" + toolId, null).andExpect(status().isOk());

        mvc.perform(get("/api/v1/organizations/" + orgId + "/environments/" + prodEnv))
                .andExpect(jsonPath("$.productIds", hasSize(2)));
        mvc.perform(get("/api/v1/organizations/" + orgId + "/tools/" + toolId))
                .andExpect(jsonPath("$.productIds", hasSize(2)));
        mvc.perform(get("/api/v1/products/" + second + "/environments"))
                .andExpect(jsonPath("$[0].id", is((int) prodEnv)));
        mvc.perform(get("/api/v1/products/" + second + "/tools")).andExpect(jsonPath("$[0].id", is((int) toolId)));
    }

    @Test
    void shouldLetAProductOverrideAnOrganizationToolsAttributesForItself() throws Exception {
        long orgId = organization("Override Org");
        long first = createdId("/api/v1/products", new ProductRequest("First", null, null, null, null, null, null,
                null, orgId));
        long second = createdId("/api/v1/products", new ProductRequest("Second", null, null, null, null, null, null,
                null, orgId));
        long env = createdId("/api/v1/products/" + first + "/environments",
                new EnvironmentRequest("production", null, false, null, null));
        long toolId = createdId("/api/v1/products/" + first + "/tools",
                new ToolRequest("Splunk", ToolCategory.LOGGING, "splunk", null, null, null, null, null,
                        List.of(new ToolEnvironmentDto(env, "https://splunk.example.com")), null));
        putJson("/api/v1/products/" + second + "/scope/environments/" + env, null).andExpect(status().isOk());

        AttributeField indexField = new AttributeField(null, null, null, "index", "second-index", null);
        ScopeItemRequest override = new ScopeItemRequest(List.of(new AttributeEntry(null, null, null,
                List.of(indexField))));
        JsonNode afterOverride = json(putJson("/api/v1/products/" + second + "/scope/tools/" + toolId, override)
                .andExpect(status().isOk()));
        JsonNode secondTool = scopeItem(afterOverride.get("tools"), toolId);
        assertThat(secondTool.get("attributes").get(0).get("fields").get(0).get("value").asText())
                .isEqualTo("second-index");

        // First product (no override) does not see Second's index value.
        JsonNode firstScope = json(mvc.perform(get("/api/v1/products/" + first + "/scope")));
        assertThat(scopeItem(firstScope.get("tools"), toolId).get("attributes")).isEmpty();
    }

    private static JsonNode scopeItem(JsonNode items, long id) {
        for (JsonNode item : items) {
            if (item.get("id").asLong() == id) {
                return item;
            }
        }
        throw new AssertionError("no scope item with id " + id);
    }

    @Test
    void shouldRejectDeletingAnOrganizationEnvironmentOrToolWhileAProductUsesIt() throws Exception {
        long orgId = organization("Guarded Org");
        long productId = createdId("/api/v1/products", new ProductRequest("Guarded", null, null, null, null, null,
                null, null, orgId));
        long env = createdId("/api/v1/products/" + productId + "/environments",
                new EnvironmentRequest("production", null, false, null, null));
        long toolId = createdId("/api/v1/products/" + productId + "/tools",
                new ToolRequest("Splunk", ToolCategory.LOGGING, "splunk", null, null, null, null, null,
                        List.of(new ToolEnvironmentDto(env, "https://splunk.example.com")), null));

        mvc.perform(delete("/api/v1/organizations/" + orgId + "/environments/" + env))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Guarded")));
        mvc.perform(delete("/api/v1/organizations/" + orgId + "/tools/" + toolId))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Guarded")));

        // Once the product stops using them, the organization can delete them.
        mvc.perform(delete("/api/v1/products/" + productId + "/environments/" + env)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/products/" + productId + "/tools/" + toolId)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/organizations/" + orgId + "/environments/" + env)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/organizations/" + orgId + "/tools/" + toolId)).andExpect(status().isNoContent());
    }

    @Test
    void shouldRejectDeletingAnOrganizationWithProductsEnvironmentsOrTools() throws Exception {
        long orgId = organization("Busy Org");
        long productId = createdId("/api/v1/products", new ProductRequest("Occupant", null, null, null, null, null,
                null, null, orgId));
        mvc.perform(delete("/api/v1/organizations/" + orgId)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/products/" + productId)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/organizations/" + orgId)).andExpect(status().isNoContent());
    }

    @Test
    void shouldIsolateEnvironmentsAndToolsBetweenOrganizations() throws Exception {
        long orgA = organization("Org A");
        long orgB = organization("Org B");
        long productA = createdId("/api/v1/products", new ProductRequest("ProductA", null, null, null, null, null,
                null, null, orgA));
        long productB = createdId("/api/v1/products", new ProductRequest("ProductB", null, null, null, null, null,
                null, null, orgB));
        long envA = createdId("/api/v1/products/" + productA + "/environments",
                new EnvironmentRequest("production", null, false, null, null));
        // ProductB's organization has no such environment, so it cannot use it.
        putJson("/api/v1/products/" + productB + "/scope/environments/" + envA, null).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/products/" + productB + "/environments")).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void shouldCreateAProductWithoutAnOrganizationIdWhenOnlyOneOrganizationExists() throws Exception {
        organization("Only Org");
        JsonNode created = json(postJson("/api/v1/products", productRequest("Implicit")));
        assertOrganizationIdPresent(created);
    }

    private static void assertOrganizationIdPresent(JsonNode created) {
        assertThat(created.get("organizationId").isNull()).isFalse();
    }

    @Test
    void shouldRequireAnOrganizationIdWhenSeveralOrganizationsExist() throws Exception {
        organization("Org One");
        organization("Org Two");
        postJson("/api/v1/products", productRequest("Ambiguous")).andExpect(status().isBadRequest());
    }
}
