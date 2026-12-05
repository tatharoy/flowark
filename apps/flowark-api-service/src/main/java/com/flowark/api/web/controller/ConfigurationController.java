package com.flowark.api.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ConfigurationService;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.enums.ChangeAction;
import com.flowark.model.enums.ConfigurationMode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/configuration")
@Tag(name = "Configuration")
public class ConfigurationController {

    private static final String BODY_DESCRIPTION = "The product definition document (JSON). Its structure is "
            + "described by the JSON Schema at GET /api/v1/schemas/product-definition. Comments and trailing "
            + "commas are tolerated.";

    private final ConfigurationService service;

    public ConfigurationController(ConfigurationService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "getConfiguration", summary = "Export the product definition",
            description = "Returns everything configured for the product as one JSON document: environments, tools, "
                    + "platforms, systems and workflows with their attributes, dashboards and metadata. References are "
                    + "written as ids. Save it as a backup, edit it, and apply it again with PUT, or copy it to set up "
                    + "another product. Applying the exported document unchanged changes nothing.",
            responses = @ApiResponse(responseCode = "200", description = "The product definition document.",
                    content = @Content(mediaType = "application/json", schema = @Schema(type = "object"))))
    @Errors(404)
    public JsonNode get(@PathVariable Long productId) {
        log.info("export the product definition of product {}", productId);
        JsonNode document = service.get(productId);
        log.debug("exported the product definition of product {} ({} top-level sections)", productId,
                document.size());
        return document;
    }

    @PostMapping("/validate")
    @Operation(operationId = "validateConfiguration", summary = "Check a product definition (dry run)",
            description = "Checks a definition document against the JSON Schema and against the product (unique names, "
                    + "references to environments, tools, platforms and systems, regions) and returns the plan: what "
                    + "would be created, updated, left unchanged or deleted. Nothing is saved. A document with "
                    + "problems still returns 200 with `valid: false` and every problem with the JSON pointer of the "
                    + "offending part and, for unknown names, the closest known name. Pass `mode=sync` to see which "
                    + "items a sync would delete.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(description = BODY_DESCRIPTION,
                    required = true, content = @Content(mediaType = "application/json", schema = @Schema(type = "object"),
                            examples = @ExampleObject(name = "Small product", value = ApiExamples.CONFIGURATION))))
    @Errors({400, 404})
    public ConfigurationPlan validate(@PathVariable Long productId,
                                      @RequestParam(defaultValue = "merge") String mode,
                                      @RequestBody String body) {
        ConfigurationMode parsed = parseMode(mode);
        log.info("validate a product definition for product {} in mode {}", productId, parsed);
        ConfigurationPlan plan = service.validate(productId, body, parsed);
        log.info("product definition for product {} checked: valid {}, {} changes planned, {} errors, {} warnings",
                productId, plan.valid(), count(plan.changes()), count(plan.errors()), count(plan.warnings()));
        return plan;
    }

    @PutMapping
    @Operation(operationId = "applyConfiguration", summary = "Apply a product definition",
            description = "Creates and updates everything the document lists, in one transaction: either all of it is "
                    + "applied or none. Items are matched by `id` when given, otherwise by name, and references "
                    + "between items may use names or ids. With `mode=merge` (default) nothing is deleted. With "
                    + "`mode=sync` and `prune=true` items the document leaves out are deleted too, except those that "
                    + "are still in use (a system in a workflow, a platform with systems...), which fail the whole "
                    + "request with 400. With `dryRun=true` the plan is returned and nothing is written. The individual "
                    + "create/update APIs keep working next to this one.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(description = BODY_DESCRIPTION,
                    required = true, content = @Content(mediaType = "application/json", schema = @Schema(type = "object"),
                            examples = @ExampleObject(name = "Small product", value = ApiExamples.CONFIGURATION))))
    @Errors({400, 404, 409})
    public ConfigurationPlan apply(@PathVariable Long productId,
                                   @RequestParam(defaultValue = "merge") String mode,
                                   @RequestParam(defaultValue = "false") boolean dryRun,
                                   @RequestParam(defaultValue = "false") boolean prune,
                                   @RequestBody String body) {
        ConfigurationMode parsed = parseMode(mode);
        log.info("apply a product definition to product {} in mode {} (prune {}, dry run {})", productId, parsed,
                prune, dryRun);
        ConfigurationPlan plan = service.apply(productId, body, parsed, prune, dryRun);
        log.info("product definition applied to product {}: applied {}, dry run {}, created {}, updated {}, "
                        + "deleted {}, unchanged {}, {} errors", productId, plan.applied(), plan.dryRun(),
                changes(plan, ChangeAction.CREATE), changes(plan, ChangeAction.UPDATE),
                changes(plan, ChangeAction.DELETE), changes(plan, ChangeAction.UNCHANGED), count(plan.errors()));
        return plan;
    }

    private static int count(List<?> list) {
        return list == null ? 0 : list.size();
    }

    private static long changes(ConfigurationPlan plan, ChangeAction action) {
        return plan.changes() == null ? 0 : plan.changes().stream().filter(c -> c.action() == action).count();
    }

    static ConfigurationMode parseMode(String value) {
        try {
            return ConfigurationMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("mode must be merge or sync");
        }
    }
}
