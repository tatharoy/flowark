package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fails when an endpoint, tag, parameter or model field is added without documentation. */
class OpenApiDocsIT extends AbstractApiIT {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

    private JsonNode docs;

    @BeforeEach
    void loadDocs() throws Exception {
        docs = json(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
    }

    private List<String> operations() {
        List<String> ids = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> paths = docs.get("paths").fields(); paths.hasNext(); ) {
            Map.Entry<String, JsonNode> path = paths.next();
            path.getValue().fieldNames().forEachRemaining(method -> {
                if (METHODS.contains(method)) {
                    ids.add(method.toUpperCase() + " " + path.getKey());
                }
            });
        }
        return ids;
    }

    private JsonNode operation(String key) {
        String[] parts = key.split(" ", 2);
        return docs.get("paths").get(parts[1]).get(parts[0].toLowerCase());
    }

    @Test
    void shouldDescribeTheApiAndItsQuickStart() {
        JsonNode info = docs.get("info");
        assertThat(info.get("title").asText()).isEqualTo("Flowark API");
        assertThat(info.get("description").asText()).contains("Quick start").contains("deep links")
                .contains("read-only");
        assertThat(info.get("license").get("name").asText()).isEqualTo("AGPL-3.0");
    }

    @Test
    void shouldDescribeEveryTagInOrder() {
        List<String> names = new ArrayList<>();
        for (JsonNode tag : docs.get("tags")) {
            names.add(tag.get("name").asText());
            assertThat(tag.path("description").asText()).as("tag " + tag.get("name")).isNotBlank();
        }
        assertThat(names).containsExactly("Investigations", "Organizations", "Products", "Environments", "Tools",
                "Platforms", "Systems", "Workflows", "Setup Wizard", "Settings", "Configuration", "Attributes",
                "Catalog", "Schemas", "Onboarding", "Ask", "Prompts", "Agent tools", "Export");
        Set<String> used = new HashSet<>();
        operations().forEach(op -> operation(op).get("tags").forEach(t -> used.add(t.asText())));
        assertThat(names).containsAll(used);
    }

    @Test
    void shouldDocumentEveryOperationWithSummaryDescriptionAndId() {
        List<String> operations = operations();
        assertThat(operations).hasSizeGreaterThanOrEqualTo(45);
        Set<String> ids = new HashSet<>();
        for (String key : operations) {
            JsonNode op = operation(key);
            assertThat(op.path("summary").asText()).as(key + " summary").isNotBlank();
            assertThat(op.path("description").asText()).as(key + " description").hasSizeGreaterThan(30);
            String id = op.path("operationId").asText();
            assertThat(id).as(key + " operationId").isNotBlank().doesNotContain("_");
            assertThat(ids.add(id)).as("duplicate operationId " + id).isTrue();
            assertThat(op.get("tags")).as(key + " tags").isNotEmpty();
        }
    }

    @Test
    void shouldDocumentEveryParameter() {
        for (String key : operations()) {
            JsonNode parameters = operation(key).path("parameters");
            for (JsonNode p : parameters) {
                assertThat(p.path("description").asText()).as(key + " parameter " + p.get("name")).isNotBlank();
            }
        }
    }

    /** Swagger UI aborts "Execute" (spinner forever, no request sent) when an example does not fit its type. */
    @Test
    void shouldGiveEveryParameterAnExampleOfItsOwnType() {
        int checked = 0;
        for (String key : operations()) {
            for (JsonNode p : operation(key).path("parameters")) {
                if (!p.has("example")) {
                    continue;
                }
                checked++;
                JsonNode schema = p.get("schema");
                String type = schema.path("type").asText();
                String label = key + " " + p.get("name").asText() + " = " + p.get("example");
                if ("array".equals(type)) {
                    assertThat(p.get("example").isArray()).as(label).isTrue();
                } else if ("integer".equals(type) || "number".equals(type)) {
                    assertThat(p.get("example").isNumber()).as(label).isTrue();
                } else if ("boolean".equals(type)) {
                    assertThat(p.get("example").isBoolean()).as(label).isTrue();
                }
            }
        }
        assertThat(checked).isGreaterThan(40);
    }

    @Test
    void shouldDescribePagingParametersWithTheAllowedSortProperties() {
        JsonNode parameters = operation("GET /api/v1/products/{productId}/systems").get("parameters");
        List<String> names = new ArrayList<>();
        for (JsonNode p : parameters) {
            names.add(p.get("name").asText());
            if ("sort".equals(p.get("name").asText())) {
                assertThat(p.get("description").asText()).contains("property,direction");
                assertThat(p.get("example").get(0).asText()).isEqualTo("name,asc");
            }
        }
        assertThat(names).contains("page", "size", "sort", "q", "type", "environmentId");
    }

    @Test
    void shouldDocumentErrorResponsesWithTheSharedErrorBody() {
        assertThat(docs.get("components").get("schemas").has("ErrorResponse")).isTrue();
        for (String key : operations()) {
            JsonNode responses = operation(key).get("responses");
            assertThat(responses.has("500")).as(key + " documents 500").isTrue();
            responses.fieldNames().forEachRemaining(code -> {
                if (code.startsWith("4") || code.startsWith("5")) {
                    JsonNode schema = responses.get(code).get("content").get("application/json").get("schema");
                    assertThat(schema.get("$ref").asText()).as(key + " " + code).endsWith("/ErrorResponse");
                    assertThat(responses.get(code).path("description").asText()).as(key + " " + code).isNotBlank();
                }
            });
            if (key.contains("{id}") || key.contains("{productId}")) {
                assertThat(responses.has("404")).as(key + " documents 404").isTrue();
            }
            if (key.startsWith("POST") && !key.contains("/investigations") && !key.contains("/validate")
                    && !key.contains("/import") && !key.contains("/complete") && !key.contains("/setup")
                    && !key.contains("/attributes/") && !key.contains("/ask")
                    && !key.contains("/agent-tools") && !key.contains("/connectors/")
                    // converting or testing a query saves nothing, so there is nothing to conflict with
                    && !key.contains("/prompts/")) {
                assertThat(responses.has("409")).as(key + " documents 409").isTrue();
            }
        }
    }

    @Test
    void shouldGiveRequestExamplesForTheComplexOperations() {
        assertThat(examples("POST /api/v1/products/{productId}/investigations")).hasSize(3);
        assertThat(examples("POST /api/v1/products/{productId}/systems")).hasSize(2);
        assertThat(examples("POST /api/v1/products/{productId}/tools")).hasSize(2);
        assertThat(examples("POST /api/v1/products/{productId}/workflows")).hasSize(1);
        assertThat(examples("POST /api/v1/products")).hasSize(1);
        assertThat(examples("POST /api/v1/products/{productId}/platforms")).hasSize(2);
        assertThat(examples("PUT /api/v1/products/{productId}/setup/state")).hasSize(1);
        JsonNode value = operation("POST /api/v1/products/{productId}/investigations").get("requestBody")
                .get("content").get("application/json").get("examples").get("Mode A - identifier in a workflow")
                .get("value");
        assertThat(value.get("environmentId").asInt()).isEqualTo(3);
    }

    private List<String> examples(String operation) {
        List<String> names = new ArrayList<>();
        JsonNode examples = operation(operation).get("requestBody").get("content").get("application/json")
                .get("examples");
        assertThat(examples).as(operation + " examples").isNotNull();
        examples.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void shouldDescribeAndExemplifyEveryModelField() {
        JsonNode schemas = docs.get("components").get("schemas");
        List<String> problems = new ArrayList<>();
        assertThat(schemas.size()).isGreaterThanOrEqualTo(60);
        for (Iterator<Map.Entry<String, JsonNode>> it = schemas.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> schema = it.next();
            JsonNode properties = schema.getValue().get("properties");
            if (properties == null) {
                continue;
            }
            if (schema.getValue().path("description").asText().isBlank()) {
                problems.add(schema.getKey() + " has no description");
            }
            for (Iterator<Map.Entry<String, JsonNode>> props = properties.fields(); props.hasNext(); ) {
                Map.Entry<String, JsonNode> prop = props.next();
                JsonNode p = prop.getValue();
                boolean reference = p.has("$ref") || p.has("allOf");
                String where = schema.getKey() + "." + prop.getKey();
                if (!reference && p.path("description").asText().isBlank()) {
                    problems.add(where + " has no description");
                }
                String type = p.path("type").asText();
                boolean primitive = Set.of("string", "integer", "number", "boolean").contains(type);
                if (primitive && !p.has("example") && !p.has("enum") && !p.has("format")) {
                    problems.add(where + " has no example");
                }
            }
        }
        assertThat(problems).as("undocumented model fields").isEmpty();
    }

    @Test
    void shouldDescribeEnumsAndFieldsWithConcreteExamples() {
        JsonNode product = docs.get("components").get("schemas").get("ProductRequest");
        assertThat(product.get("description").asText()).contains("belongs to one organization");
        assertThat(product.get("properties").get("name").get("description").asText()).contains("unique");
        assertThat(product.get("properties").get("name").get("example").asText()).isEqualTo("Payments Platform");
        JsonNode system = docs.get("components").get("schemas").get("SystemRequest").get("properties");
        assertThat(system.get("platformId").get("description").asText()).contains("platform");
        assertThat(system.get("type").get("description").asText()).contains("lowercase");
        assertThat(docs.get("components").get("schemas").get("InvestigationRequest").get("description").asText())
                .contains("mode A").contains("mode B").contains("mode C");
    }
}
