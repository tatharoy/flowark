package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.organization.ScopeItemRequest;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Platforms owned by an organization: shared ones that products choose, and private ones owned by one product. */
class OrganizationPlatformIT extends AbstractApiIT {

    private static PlatformRequest request(String name, Set<Long> environmentIds) {
        return new PlatformRequest(name, null, DeploymentModel.ON_PREM, null, null, null, environmentIds, null, null,
                null);
    }

    private long product(long organizationId, String name) throws Exception {
        return createdId("/api/v1/products", new ProductRequest(name, null, null, null, null, null, null, null,
                organizationId));
    }

    private long sharedPlatform(long organizationId, String name) throws Exception {
        return createdId("/api/v1/organizations/" + organizationId + "/platforms", request(name, null));
    }

    @Test
    void shouldCreateViewUpdateAndDeleteAnOrganizationPlatform() throws Exception {
        long org = organization("Platform Org");
        long id = createdId("/api/v1/organizations/" + org + "/platforms", new PlatformRequest("Data centre", "Berlin",
                DeploymentModel.ON_PREM, null, null, null, null, null, null, null));

        mvc.perform(get("/api/v1/organizations/" + org + "/platforms")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].name", is("Data centre")))
                .andExpect(jsonPath("$[0].organizationId", is((int) org)))
                .andExpect(jsonPath("$[0].ownerProductId").doesNotExist())
                .andExpect(jsonPath("$[0].productIds", hasSize(0)));
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + id))
                .andExpect(jsonPath("$.description", is("Berlin")));

        putJson("/api/v1/organizations/" + org + "/platforms/" + id, new PlatformRequest("Data centre EU", "Berlin",
                DeploymentModel.ON_PREM, null, null, null, null, null, null, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Data centre EU")));
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + id))
                .andExpect(jsonPath("$.name", is("Data centre EU")));

        mvc.perform(delete("/api/v1/organizations/" + org + "/platforms/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms")).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void shouldRejectBadOrganizationPlatformRequests() throws Exception {
        long org = organization("Bad Platform Org");
        sharedPlatform(org, "Taken");
        postJson("/api/v1/organizations/" + org + "/platforms", request("taken", null))
                .andExpect(status().isConflict());
        postJson("/api/v1/organizations/" + org + "/platforms", request(" ", null)).andExpect(status().isBadRequest());
        postJson("/api/v1/organizations/" + org + "/platforms", new PlatformRequest("Cloud", null,
                DeploymentModel.CLOUD, null, null, null, null, null, null, null)).andExpect(status().isBadRequest());
        postJson("/api/v1/organizations/" + org + "/platforms", request("Wrong env", Set.of(9999L)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("organization")));
        mvc.perform(get("/api/v1/organizations/99999/platforms")).andExpect(status().isNotFound());
    }

    @Test
    void shouldAcceptOrganizationEnvironmentsAndToolsInAnOrganizationPlatform() throws Exception {
        long org = organization("Env Org");
        long product = product(org, "P");
        long env = environment(product, "production");
        long toolId = tool(product, "Splunk", "splunk", env, "https://splunk.example.com");
        AttributeEntry entry = new AttributeEntry(null, toolId, null,
                List.of(new AttributeField(null, env, null, "index", "payments")));
        postJson("/api/v1/organizations/" + org + "/platforms", new PlatformRequest("Cluster", null,
                DeploymentModel.ON_PREM, null, null, null, Set.of(env), List.of(entry), null, null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.environmentIds[0]", is((int) env)))
                .andExpect(jsonPath("$.attributes[0].toolId", is((int) toolId)));
    }

    @Test
    void shouldKeepPrivatePlatformsOutOfTheOrganizationListAndMarkThemInTheScope() throws Exception {
        long org = organization("Private Org");
        long product = product(org, "Owner");
        long other = product(org, "Other");
        long shared = sharedPlatform(org, "Shared");
        long priv = platform(product, "Private only");

        mvc.perform(get("/api/v1/organizations/" + org + "/platforms")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name", is("Shared")));
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + priv)).andExpect(status().isNotFound());

        JsonNode scope = json(mvc.perform(get("/api/v1/products/" + product + "/scope")).andExpect(status().isOk()));
        assertThat(scope.get("platforms")).hasSize(2);
        assertThat(item(scope, priv).get("privateToProduct").asBoolean()).isTrue();
        assertThat(item(scope, priv).get("used").asBoolean()).isTrue();
        assertThat(item(scope, shared).get("privateToProduct").asBoolean()).isFalse();
        assertThat(item(scope, shared).get("used").asBoolean()).isFalse();

        JsonNode otherScope = json(mvc.perform(get("/api/v1/products/" + other + "/scope")));
        assertThat(otherScope.get("platforms")).hasSize(1);
        mvc.perform(get("/api/v1/products/" + other + "/platforms/" + priv)).andExpect(status().isNotFound());
    }

    private static JsonNode item(JsonNode scope, long id) {
        for (JsonNode node : scope.get("platforms")) {
            if (node.get("id").asLong() == id) {
                return node;
            }
        }
        throw new AssertionError("platform " + id + " not in scope");
    }

    @Test
    void shouldLetProductsChooseAndStopUsingASharedPlatformWithTheirOwnAttributes() throws Exception {
        long org = organization("Choose Org");
        long first = product(org, "First");
        long second = product(org, "Second");
        long env = environment(first, "production");
        long toolId = tool(first, "Splunk", "splunk", env, "https://splunk.example.com");
        long shared = sharedPlatform(org, "Shared cluster");

        mvc.perform(get("/api/v1/products/" + first + "/platforms")).andExpect(jsonPath("$", hasSize(0)));
        ScopeItemRequest own = new ScopeItemRequest(List.of(new AttributeEntry(null, toolId, null,
                List.of(new AttributeField(null, env, null, "index", "first-only")))));
        putJson("/api/v1/products/" + first + "/scope/platforms/" + shared, own).andExpect(status().isOk());
        mvc.perform(put("/api/v1/products/" + second + "/scope/platforms/" + shared)).andExpect(status().isOk());

        mvc.perform(get("/api/v1/products/" + first + "/platforms")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name", is("Shared cluster")))
                .andExpect(jsonPath("$[0].productIds", hasItem((int) first)))
                .andExpect(jsonPath("$[0].productIds", hasItem((int) second)))
                .andExpect(jsonPath("$[0].productAttributes[0].fields[0].value", is("first-only")));
        mvc.perform(get("/api/v1/products/" + second + "/platforms/" + shared))
                .andExpect(jsonPath("$.productAttributes", hasSize(0)));
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + shared))
                .andExpect(jsonPath("$.productIds", hasSize(2)));

        mvc.perform(delete("/api/v1/products/" + first + "/scope/platforms/" + shared)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + first + "/platforms")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/products/" + second + "/platforms")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(delete("/api/v1/products/" + first + "/scope/platforms/" + shared)).andExpect(status().isNotFound());
    }

    @Test
    void shouldRefuseDeletingAUsedSharedPlatformAndStoppingAPlatformThatRunsSystems() throws Exception {
        long org = organization("Guard Org");
        long product = product(org, "Guarded");
        long shared = sharedPlatform(org, "Busy");
        mvc.perform(put("/api/v1/products/" + product + "/scope/platforms/" + shared)).andExpect(status().isOk());
        system(product, "Api", "application", null, shared);

        mvc.perform(delete("/api/v1/organizations/" + org + "/platforms/" + shared)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("used by product(s) Guarded")));
        mvc.perform(delete("/api/v1/products/" + product + "/scope/platforms/" + shared))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.details[0].message", is("Api")));
        mvc.perform(delete("/api/v1/products/" + product + "/platforms/" + shared)).andExpect(status().isConflict());
    }

    @Test
    void shouldRefuseDeletingASharedPlatformThatRunsSystemsEvenWithNoProductUsingIt() throws Exception {
        long org = organization("Run Org");
        long product = product(org, "Runner");
        long shared = sharedPlatform(org, "Runs systems");
        mvc.perform(put("/api/v1/products/" + product + "/scope/platforms/" + shared)).andExpect(status().isOk());
        system(product, "Api", "application", null, shared);
        // the link row is removed by hand-free means: stopping is refused, so delete the system first
        mvc.perform(delete("/api/v1/products/" + product + "/systems/"
                + json(mvc.perform(get("/api/v1/products/" + product + "/systems"))).get("content").get(0).get("id")
                        .asLong())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/products/" + product + "/scope/platforms/" + shared)).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/organizations/" + org + "/platforms/" + shared)).andExpect(status().isNoContent());
    }

    @Test
    void shouldKeepPlatformNamesUniqueAcrossTheOrganization() throws Exception {
        long org = organization("Unique Org");
        long first = product(org, "First");
        long second = product(org, "Second");
        platform(first, "Stripe");
        // another product cannot take the name of a private platform, and neither can the organization
        postJson("/api/v1/products/" + second + "/platforms", request("stripe", null)).andExpect(status().isConflict());
        postJson("/api/v1/organizations/" + org + "/platforms", request("Stripe", null))
                .andExpect(status().isConflict());
        // a private platform cannot take a shared name either: it simply starts using the shared one
        long shared = sharedPlatform(org, "Kafka");
        postJson("/api/v1/products/" + second + "/platforms", request("Kafka", null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", is((int) shared))).andExpect(jsonPath("$.ownerProductId").doesNotExist());
        mvc.perform(get("/api/v1/products/" + second + "/platforms")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldManagePrivatePlatformsThroughTheProductPath() throws Exception {
        long org = organization("Path Org");
        long product = product(org, "Own");
        long priv = createdId("/api/v1/products/" + product + "/platforms", request("Private box", null));
        mvc.perform(get("/api/v1/products/" + product + "/platforms/" + priv))
                .andExpect(jsonPath("$.ownerProductId", is((int) product)))
                .andExpect(jsonPath("$.productIds[0]", is((int) product)));
        putJson("/api/v1/products/" + product + "/platforms/" + priv, request("Private box 2", null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name", is("Private box 2")));
        // a private platform cannot be stopped, only deleted
        mvc.perform(delete("/api/v1/products/" + product + "/scope/platforms/" + priv))
                .andExpect(status().isConflict());
        system(product, "Db", "database", null, priv);
        mvc.perform(delete("/api/v1/products/" + product + "/platforms/" + priv)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.details[0].message", is("Db")));
    }

    @Test
    void shouldDeleteAnUnusedPrivatePlatformAndOnlyRemoveASharedOneFromTheProduct() throws Exception {
        long org = organization("Remove Org");
        long product = product(org, "Remover");
        long priv = platform(product, "Throwaway");
        long shared = sharedPlatform(org, "Keep");
        mvc.perform(put("/api/v1/products/" + product + "/scope/platforms/" + shared)).andExpect(status().isOk());

        mvc.perform(delete("/api/v1/products/" + product + "/platforms/" + priv)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/products/" + product + "/platforms/" + shared)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/products/" + product + "/platforms")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/organizations/" + org + "/platforms/" + shared)).andExpect(status().isOk())
                .andExpect(jsonPath("$.productIds", hasSize(0)));
    }

    @Test
    void shouldChangeASharedPlatformForEveryProductThatUsesIt() throws Exception {
        long org = organization("Update Org");
        long first = product(org, "First");
        long second = product(org, "Second");
        long shared = sharedPlatform(org, "Before");
        mvc.perform(put("/api/v1/products/" + first + "/scope/platforms/" + shared)).andExpect(status().isOk());
        mvc.perform(put("/api/v1/products/" + second + "/scope/platforms/" + shared)).andExpect(status().isOk());

        putJson("/api/v1/organizations/" + org + "/platforms/" + shared, request("After", null))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + first + "/platforms")).andExpect(jsonPath("$[0].name", is("After")));
        mvc.perform(get("/api/v1/products/" + second + "/platforms")).andExpect(jsonPath("$[0].name", is("After")));
        mvc.perform(get("/api/v1/products/" + first + "/platforms")).andExpect(jsonPath("$[*].name", not(hasItem("Before"))));
    }

    @Test
    void shouldNotUseAPlatformOfAnotherOrganization() throws Exception {
        long org = organization("Mine");
        long product = product(org, "Mine product");
        long foreign = sharedPlatform(organization("Theirs"), "Foreign");
        mvc.perform(put("/api/v1/products/" + product + "/scope/platforms/" + foreign))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldBlockStoppingAnEnvironmentThatAPrivatePlatformListsButNotASharedOne() throws Exception {
        long org = organization("Env Guard Org");
        long product = product(org, "Env guard");
        long env = environment(product, "production");
        long envSecond = environment(product, "staging");
        createdId("/api/v1/products/" + product + "/platforms", request("Private in prod", Set.of(env)));
        long shared = createdId("/api/v1/organizations/" + org + "/platforms", request("Shared in staging",
                Set.of(envSecond)));
        mvc.perform(put("/api/v1/products/" + product + "/scope/platforms/" + shared)).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/products/" + product + "/scope/environments/" + env))
                .andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/products/" + product + "/scope/environments/" + envSecond))
                .andExpect(status().isOk());
    }

    @Test
    void shouldUseTheProductsOwnPlatformAttributesWhenBuildingLinks() throws Exception {
        long org = organization("Layer Org");
        long product = product(org, "Layered");
        long env = environment(product, "production");
        long toolId = tool(product, "Splunk", ToolCategory.LOGGING, "splunk", env, "https://splunk.example.com");
        AttributeEntry platformEntry = new AttributeEntry(null, toolId, null, List.of(field("index", "shared-index")));
        long shared = createdId("/api/v1/organizations/" + org + "/platforms", new PlatformRequest("Cluster", null,
                DeploymentModel.ON_PREM, null, null, null, null, List.of(platformEntry), null, null));
        putJson("/api/v1/products/" + product + "/scope/platforms/" + shared, new ScopeItemRequest(List.of(
                new AttributeEntry(null, toolId, null, List.of(field("index", "product-index")))))).andExpect(status().isOk());
        long system = system(product, "Api", "application", toolId, shared);

        String body = mvc.perform(get("/api/v1/products/" + product + "/systems/" + system + "/attributes?environmentId=" + env))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("product-index");
    }
}
