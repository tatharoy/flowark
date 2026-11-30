package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/schemas")
@Tag(name = "Schemas")
public class SchemaController {

    private static final MediaType SCHEMA_JSON = MediaType.parseMediaType("application/schema+json");

    private final String productDefinitionSchema;

    public SchemaController() {
        try (InputStream in = new ClassPathResource("schema/product-definition-v1.schema.json").getInputStream()) {
            this.productDefinitionSchema = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("The product definition schema is missing from the model jar", e);
        }
    }

    @GetMapping(value = "/product-definition", produces = "application/schema+json")
    @Operation(operationId = "getProductDefinitionSchema", summary = "Get the product definition JSON Schema",
            description = "Returns the JSON Schema (draft 2020-12) of the product definition document: environments, "
                    + "tools, platforms, systems and workflows, with their attributes, dashboards and metadata. Use it "
                    + "in your editor for autocomplete and validation while writing a definition by hand, or in CI to "
                    + "check a file before applying it. The schema checks structure and values; references between "
                    + "objects (ids, names, regions) and unique names are checked by the server when the document is "
                    + "applied.\n\nExample: `GET /api/v1/schemas/product-definition`",
            responses = @ApiResponse(responseCode = "200", description = "The JSON Schema document.",
                    content = @Content(mediaType = "application/schema+json", schema = @Schema(type = "object"))))
    @Errors({})
    public ResponseEntity<String> productDefinition() {
        log.info("get the product definition JSON schema");
        ResponseEntity<String> response = ResponseEntity.ok().contentType(SCHEMA_JSON).body(productDefinitionSchema);
        log.debug("returned the product definition JSON schema ({} characters)", productDefinitionSchema.length());
        return response;
    }
}
