package com.flowark.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlatformIT extends AbstractApiIT {

    private long productId;
    private long prod;
    private long staging;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production", true);
        staging = environment(productId, "staging");
        base = "/api/v1/products/" + productId + "/platforms";
    }

    private PlatformRequest cloud(String name, List<Location> locations, List<AttributeEntry> attributes) {
        return new PlatformRequest(name, "desc", DeploymentModel.CLOUD, CloudProvider.AZURE, locations,
                PlatformType.KUBERNETES, Set.of(prod, staging), attributes, null, Map.of("owner", "platform"));
    }

    @Test
    void shouldCreateACloudPlatformWithLocationsAttributesAndDashboards() throws Exception {
        PlatformRequest request = new PlatformRequest("Azure AKS", "desc", DeploymentModel.CLOUD, CloudProvider.AZURE,
                List.of(new Location("eastus", "East US", true), new Location("northcentralus", null, false)),
                PlatformType.KUBERNETES, Set.of(prod), List.of(new AttributeEntry(ToolCategory.LOGGING, null, null,
                List.of(new AttributeField(null, prod, "eastus", "kubernetes.cluster", "aks-prod")))),
                List.of(new Dashboard("AKS", "https://dynatrace.example.com/d/aks", null, null, null, prod, null, null,
                        null)), Map.of("owner", "platform"));
        postJson(base, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.deploymentModel", is("cloud")))
                .andExpect(jsonPath("$.provider", is("azure")))
                .andExpect(jsonPath("$.type", is("kubernetes")))
                .andExpect(jsonPath("$.locations", hasSize(2)))
                .andExpect(jsonPath("$.locations[0].default", is(true)))
                .andExpect(jsonPath("$.locations[1].default", is(false)))
                .andExpect(jsonPath("$.environmentIds[0]", is((int) prod)))
                .andExpect(jsonPath("$.attributes[0].fields[0].region", is("eastus")))
                .andExpect(jsonPath("$.dashboards[0].name", is("AKS")))
                .andExpect(jsonPath("$.metadata.owner", is("platform")));
    }

    @Test
    void shouldStoreTheKindForAVersionOnePlatformTypeAndRejectUnknownTypes() throws Exception {
        postJson(base, Map.of("name", "Old EKS", "deploymentModel", "cloud", "provider", "aws", "type", "eks"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.type", is("kubernetes")));
        postJson(base, Map.of("name", "Fargate", "deploymentModel", "cloud", "provider", "aws",
                "type", "container_service")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.type", is("container_service")));
        postJson(base, Map.of("name", "Odd", "deploymentModel", "other", "type", "openshift"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRequireAProviderOnlyForCloudPlatforms() throws Exception {
        postJson(base, new PlatformRequest("No provider", null, DeploymentModel.CLOUD, null, null, null, null, null,
                null, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("needs a provider")));
        postJson(base, new PlatformRequest("SaaS", null, DeploymentModel.SAAS, CloudProvider.AWS, null, null, null,
                null, null, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("only allowed for cloud")));
        postJson(base, new PlatformRequest("Plain SaaS", null, DeploymentModel.SAAS, null, null, null, null, null,
                null, null)).andExpect(status().isCreated());
    }

    @Test
    void shouldAllowAtMostOneDefaultLocationAndNoDuplicates() throws Exception {
        postJson(base, cloud("Two defaults", List.of(new Location("a", null, true), new Location("b", null, true)),
                null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("default")));
        postJson(base, cloud("Twice", List.of(new Location("a", null, false), new Location("A", null, false)), null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectARegionThatIsNotALocationOfThePlatform() throws Exception {
        List<AttributeEntry> attributes = List.of(new AttributeEntry(null, null, null,
                List.of(new AttributeField(null, prod, "mars", "cluster", "c"))));
        postJson(base, cloud("Bad region", List.of(new Location("eastus", null, true)), attributes))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("mars")));
    }

    @Test
    void shouldRejectDuplicateNamesAndForeignEnvironments() throws Exception {
        postJson(base, cloud("Same", null, null)).andExpect(status().isCreated());
        postJson(base, cloud("same", null, null)).andExpect(status().isConflict());
        long other = product("Other");
        long foreign = environment(other, "production");
        postJson(base, new PlatformRequest("Foreign", null, DeploymentModel.OTHER, null, null, null, Set.of(foreign),
                null, null, null)).andExpect(status().isBadRequest());
    }

    @Test
    void shouldUpdateListAndGetPlatforms() throws Exception {
        long id = createdId(base, cloud("Zeta", null, null));
        createdId(base, cloud("Alpha", null, null));
        putJson(base + "/" + id, new PlatformRequest("Zeta renamed", null, DeploymentModel.ON_PREM, null,
                List.of(new Location("frankfurt", null, true)), PlatformType.BARE_METAL, Set.of(), null, null, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deploymentModel", is("on-prem")))
                .andExpect(jsonPath("$.environmentIds", hasSize(0)));
        mvc.perform(get(base)).andExpect(jsonPath("$[0].name", is("Alpha"))).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get(base + "/" + id)).andExpect(jsonPath("$.name", is("Zeta renamed")));
        mvc.perform(get(base + "/9999")).andExpect(status().isNotFound());
    }

    @Test
    void shouldBlockDeletingAPlatformWithSystemsAndAnEnvironmentUsedByAPlatform() throws Exception {
        long id = createdId(base, cloud("Busy", null, null));
        system(productId, "Api", "application", null, id);
        mvc.perform(delete(base + "/" + id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.details[0].message", is("Api")));
        mvc.perform(delete("/api/v1/products/" + productId + "/environments/" + prod))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Busy")));
        long empty = createdId(base, cloud("Empty", null, null));
        mvc.perform(delete(base + "/" + empty)).andExpect(status().isNoContent());
    }
}
