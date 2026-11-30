package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The product definition schema accepts the example and rejects the mistakes found in the original sample. */
class ProductDefinitionSchemaTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private JsonSchema schema;

    @BeforeEach
    void loadSchema() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/schema/product-definition-v1.schema.json")) {
            assertThat(in).as("schema is packaged in the model jar").isNotNull();
            schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
        }
    }

    private ObjectNode example() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/flowark-demo.json")) {
            return (ObjectNode) mapper.readTree(in);
        }
    }

    private Set<ValidationMessage> validate(JsonNode document) {
        return schema.validate(document);
    }

    private Set<ValidationMessage> mutated(Consumer<ObjectNode> change) throws IOException {
        ObjectNode document = example();
        change.accept(document);
        return validate(document);
    }

    private ObjectNode first(ObjectNode document, String array) {
        return (ObjectNode) document.get(array).get(0);
    }

    @Test
    void shouldAcceptTheExampleDocument() throws IOException {
        assertThat(validate(example())).isEmpty();
    }

    @Test
    void shouldAcceptAMinimalDocument() throws IOException {
        assertThat(validate(mapper.readTree("{\"version\":\"flowark/v1\",\"product\":\"P\"}"))).isEmpty();
    }

    @Test
    void shouldRejectTheTrailingSpaceEnvKeyFromTheSample() throws IOException {
        Set<ValidationMessage> errors = mutated(d -> {
            ObjectNode field = (ObjectNode) first(d, "platforms").get("attributes").get(0).get("fields").get(0);
            field.put("env ", 1);
        });
        assertThat(errors).isNotEmpty();
        assertThat(errors.toString()).contains("env ");
    }

    @Test
    void shouldRejectUnknownTopLevelProperties() throws IOException {
        assertThat(mutated(d -> d.put("enviroments", "typo"))).isNotEmpty();
        assertThat(mutated(d -> d.put("version", "flowark/v2"))).isNotEmpty();
    }

    @Test
    void shouldRejectToolCategoriesOutsideTheEnum() throws IOException {
        assertThat(mutated(d -> first(d, "tools").put("category", "Broker"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "tools").put("category", "other"))).isEmpty();
    }

    @Test
    void shouldRequireAProviderOnlyForCloudPlatforms() throws IOException {
        assertThat(mutated(d -> first(d, "platforms").remove("provider"))).isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) d.get("platforms").get(2)).put("provider", "azure"))).isNotEmpty();
    }

    @Test
    void shouldRejectSnakeCaseDeploymentModel() throws IOException {
        assertThat(mutated(d -> {
            ObjectNode platform = first(d, "platforms");
            platform.put("deployment_model", platform.remove("deploymentModel").asText());
        })).isNotEmpty();
    }

    @Test
    void shouldRequireLocationsToBeObjects() throws IOException {
        assertThat(mutated(d -> first(d, "platforms").set("locations", mapper.createArrayNode().add("eastus"))))
                .isNotEmpty();
        assertThat(mutated(d -> first(d, "platforms").set("locations",
                mapper.createArrayNode().add(mapper.createObjectNode().put("label", "no name"))))).isNotEmpty();
    }

    @Test
    void shouldRequireFieldsOrAToolInEveryAttributeEntry() throws IOException {
        assertThat(mutated(d -> ((ArrayNode) first(d, "systems").get("attributes")).add(mapper.createObjectNode())))
                .isNotEmpty();
        assertThat(mutated(d -> ((ArrayNode) first(d, "systems").get("attributes"))
                .add(mapper.createObjectNode().set("fields", mapper.createArrayNode())))).isNotEmpty();
        assertThat(mutated(d -> ((ArrayNode) first(d, "systems").get("attributes"))
                .add(mapper.createObjectNode().put("toolId", 2)))).isEmpty();
    }

    @Test
    void shouldRequireNameAndValueOnEveryField() throws IOException {
        assertThat(mutated(d -> ((ObjectNode) first(d, "platforms").get("attributes").get(0).get("fields").get(0))
                .remove("value"))).isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "platforms").get("attributes").get(0).get("fields").get(0))
                .put("name", "bad name with spaces"))).isNotEmpty();
    }

    @Test
    void shouldRequireASystemTypeInLowercaseAndAPlatform() throws IOException {
        assertThat(mutated(d -> first(d, "systems").put("type", "Application"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "systems").remove("type"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "systems").remove("platformId"))).isNotEmpty();
        assertThat(mutated(d -> {
            ObjectNode system = first(d, "systems");
            system.remove("platformId");
            system.put("platform", "Azure Greenfield AKS cluster");
        })).isEmpty();
    }

    @Test
    void shouldNotAllowTopLevelLanguageOrFrameworkOnSystems() throws IOException {
        assertThat(mutated(d -> first(d, "systems").put("language", "java"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "systems").put("framework", "Spring Boot"))).isNotEmpty();
    }

    @Test
    void shouldKeepSystemMetadataFreeFormWithTypedWellKnownKeys() throws IOException {
        assertThat(mutated(d -> ((ObjectNode) first(d, "systems").get("metadata")).put("anything", 42))).isEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "systems").get("metadata")).put("boundary", "sideways")))
                .isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "systems").get("metadata")).put("repository", "ftp://x")))
                .isNotEmpty();
    }

    @Test
    void shouldOnlyAllowHttpDashboardAndToolUrls() throws IOException {
        assertThat(mutated(d -> ((ObjectNode) first(d, "systems").get("dashboards").get(0))
                .put("url", "javascript:alert(1)"))).isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "tools").get("urls").get(0)).put("baseUrl", "splunk")))
                .isNotEmpty();
    }

    @Test
    void shouldRequireAnEnvironmentOnToolUrls() throws IOException {
        assertThat(mutated(d -> {
            ObjectNode url = (ObjectNode) first(d, "tools").get("urls").get(0);
            url.remove("environmentId");
            url.remove("environment");
        })).isNotEmpty();
    }

    @Test
    void shouldAcceptEnvironmentReferencesByIdOrNameOnPlatforms() throws IOException {
        assertThat(mutated(d -> first(d, "platforms").set("environments",
                mapper.createArrayNode().add(1).add("prod")))).isEmpty();
        assertThat(mutated(d -> first(d, "platforms").set("environments",
                mapper.createArrayNode().add(true)))).isNotEmpty();
    }

    @Test
    void shouldAllowAiAssistedButNoOtherInvestigationMode() throws IOException {
        assertThat(mutated(d -> d.put("investigationModeDefault", "ai_assisted"))).isEmpty();
        assertThat(mutated(d -> d.put("investigationModeDefault", "magic"))).isNotEmpty();
    }

    @Test
    void shouldRejectMissingRequiredNames() throws IOException {
        assertThat(mutated(d -> first(d, "environments").remove("name"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "tools").remove("vendor"))).isNotEmpty();
        assertThat(mutated(d -> d.remove("product"))).isNotEmpty();
    }

    @Test
    void shouldValidateWorkflowsByNameOrId() throws IOException {
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).put("system", 1))).isEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).put("method", "TRACE")))
                .isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("connections").get(0))
                .put("protocol", "carrier-pigeon"))).isNotEmpty();
        assertThat(mutated(d -> first(d, "workflows").remove("systems"))).isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("connections").get(0))
                .put("protocol", "object_storage_write"))).isEmpty();
    }

    @Test
    void shouldRequireAMethodOnlyForHttpEntryPoints() throws IOException {
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).remove("method")))
                .isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).put("type", "http")))
                .isEmpty();
        assertThat(mutated(d -> {
            ObjectNode entry = (ObjectNode) first(d, "workflows").get("entryPoint");
            entry.remove("method");
            entry.put("type", "schedule").put("endpoint", "0 2 * * *");
        })).isEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).put("type", "message")))
                .isNotEmpty();
        assertThat(mutated(d -> ((ObjectNode) first(d, "workflows").get("entryPoint")).put("type", "carrier")))
                .isNotEmpty();
    }
}
