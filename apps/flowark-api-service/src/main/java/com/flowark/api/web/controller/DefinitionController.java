package com.flowark.api.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ItemDefinitionService;
import com.flowark.api.service.ItemDefinitionService.Kind;
import com.flowark.model.definition.DefinitionPreview;
import com.flowark.model.definition.DefinitionRequest;
import com.flowark.model.enums.ChangeAction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platforms, systems and workflows as JSON, one kind at a time: read the current definition, validate, dry run and
 * apply a whole list (merge or sync), or edit one item. The items are the objects of the product definition schema.
 */
@Slf4j
@RestController
public class DefinitionController {

    private final ItemDefinitionService service;

    public DefinitionController(ItemDefinitionService service) {
        this.service = service;
    }

    // ---- platform (organizationId) ---------------------------------------------------------------------------------------

    @GetMapping("/api/v1/organizations/{organizationId}/platforms/definitions")
    @Tag(name = "Platforms")
    @Operation(operationId = "getOrganizationPlatformDefinitions", summary = "Get all platforms as JSON",
            description = "Returns the shared platforms of the organization as one JSON list in the shape of the "
                    + "product definition schema: names "
                    + "instead of ids, no generated fields, a fixed key order. Paste it back into the matching "
                    + "validate or apply call unchanged and every item reports `unchanged`.")
    @Errors(404)
    public JsonNode getOrganizationPlatformDefinitions(@PathVariable Long organizationId) {
        log.info("get platform definitions for organization {}", organizationId);
        JsonNode result = service.all(Kind.ORGANIZATION_PLATFORM, organizationId);
        log.debug("returned {} platform definitions for organization {}", result.size(), organizationId);
        return result;
    }

    @PostMapping("/api/v1/organizations/{organizationId}/platforms/definitions/validate")
    @Tag(name = "Platforms")
    @Operation(operationId = "validateOrganizationPlatformDefinitions", summary = "Validate platforms JSON",
            description = "Checks one object or a list of platforms against the product definition schema and the "
                    + "rules of the individual APIs, and reports what applying it would do: each item is `create`, "
                    + "`update` or `unchanged`, and in `mode` sync the ones the list leaves out are `delete`. Every "
                    + "problem is listed with its position, for example `[0].platform: Unknown platform 'x'`. "
                    + "Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more platforms", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404})
    public DefinitionPreview validateOrganizationPlatformDefinitions(@PathVariable Long organizationId,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate platform definitions for organization {} (mode {}, dry run {})",
                organizationId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.ORGANIZATION_PLATFORM, organizationId, null, request);
        log.info("platform definitions validated for organization {}: {}", organizationId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/organizations/{organizationId}/platforms/definitions")
    @Tag(name = "Platforms")
    @Operation(operationId = "applyOrganizationPlatformDefinitions", summary = "Apply platforms JSON",
            description = "Creates or updates the listed platforms by name, in one transaction: all of it or none. "
                    + "`mode` merge (default) keeps what the list does not mention; sync also deletes it, and needs "
                    + "`prune`: true, otherwise the call is refused with 400. Deletes follow the usual guards (a "
                    + "system in a workflow, a platform that runs systems or is used by a product stays and is "
                    + "reported as an error). `dryRun` returns the same preview as validate and writes nothing. "
                    + "Invalid input answers 400 with every problem in `details`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more platforms", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyOrganizationPlatformDefinitions(@PathVariable Long organizationId,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply platform definitions for organization {} (mode {}, dry run {})",
                organizationId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.ORGANIZATION_PLATFORM, organizationId, null, request);
        log.info("platform definitions applied for organization {}: {}", organizationId, summary(result));
        return result;
    }

    @GetMapping("/api/v1/organizations/{organizationId}/platforms/{id}/definition")
    @Tag(name = "Platforms")
    @Operation(operationId = "getOrganizationPlatformDefinition", summary = "Get one platform as JSON",
            description = "Returns one platform in the same deterministic JSON as the list, ready to edit and send back "
                    + "to the validate or apply call of this item.")
    @Errors(404)
    public JsonNode getOrganizationPlatformDefinition(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("get platform definition {} for organization {}", id, organizationId);
        JsonNode result = service.one(Kind.ORGANIZATION_PLATFORM, organizationId, id);
        log.debug("returned platform definition {} for organization {}", id, organizationId);
        return result;
    }

    @PostMapping("/api/v1/organizations/{organizationId}/platforms/{id}/definition/validate")
    @Tag(name = "Platforms")
    @Operation(operationId = "validateOrganizationPlatformDefinition", summary = "Validate one platform JSON",
            description = "Checks an edited platform (one object) and reports what saving it changes. The item keeps "
                    + "its id, so the name may change too. Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One platform", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404})
    public DefinitionPreview validateOrganizationPlatformDefinition(@PathVariable Long organizationId, @PathVariable Long id,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate platform definition {} for organization {} (mode {}, dry run {})",
                id, organizationId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.ORGANIZATION_PLATFORM, organizationId, id, request);
        log.info("platform definition {} validated for organization {}: {}", id, organizationId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/organizations/{organizationId}/platforms/{id}/definition")
    @Tag(name = "Platforms")
    @Operation(operationId = "applyOrganizationPlatformDefinition", summary = "Save one platform from JSON",
            description = "Replaces the platform with the edited JSON (one object), keeping its id. Invalid input "
                    + "answers 400 with every problem in `details` and changes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One platform", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyOrganizationPlatformDefinition(@PathVariable Long organizationId, @PathVariable Long id,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply platform definition {} for organization {} (mode {}, dry run {})",
                id, organizationId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.ORGANIZATION_PLATFORM, organizationId, id, request);
        log.info("platform definition {} applied for organization {}: {}", id, organizationId, summary(result));
        return result;
    }

    // ---- platform (productId) ---------------------------------------------------------------------------------------

    @GetMapping("/api/v1/products/{productId}/platforms/definitions")
    @Tag(name = "Platforms")
    @Operation(operationId = "getPlatformDefinitions", summary = "Get all platforms as JSON",
            description = "Returns the product's private platforms (the organization's shared platforms can only be "
                    + "changed in the organization) as one JSON list in the shape of the "
                    + "product definition schema: names "
                    + "instead of ids, no generated fields, a fixed key order. Paste it back into the matching "
                    + "validate or apply call unchanged and every item reports `unchanged`.")
    @Errors(404)
    public JsonNode getPlatformDefinitions(@PathVariable Long productId) {
        log.info("get platform definitions for product {}", productId);
        JsonNode result = service.all(Kind.PRODUCT_PLATFORM, productId);
        log.debug("returned {} platform definitions for product {}", result.size(), productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/platforms/definitions/validate")
    @Tag(name = "Platforms")
    @Operation(operationId = "validatePlatformDefinitions", summary = "Validate platforms JSON",
            description = "Checks one object or a list of platforms against the product definition schema and the "
                    + "rules of the individual APIs, and reports what applying it would do: each item is `create`, "
                    + "`update` or `unchanged`, and in `mode` sync the ones the list leaves out are `delete`. Every "
                    + "problem is listed with its position, for example `[0].platform: Unknown platform 'x'`. "
                    + "Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more platforms", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404})
    public DefinitionPreview validatePlatformDefinitions(@PathVariable Long productId,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate platform definitions for product {} (mode {}, dry run {})",
                productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.PRODUCT_PLATFORM, productId, null, request);
        log.info("platform definitions validated for product {}: {}", productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/platforms/definitions")
    @Tag(name = "Platforms")
    @Operation(operationId = "applyPlatformDefinitions", summary = "Apply platforms JSON",
            description = "Creates or updates the listed platforms by name, in one transaction: all of it or none. "
                    + "`mode` merge (default) keeps what the list does not mention; sync also deletes it, and needs "
                    + "`prune`: true, otherwise the call is refused with 400. Deletes follow the usual guards (a "
                    + "system in a workflow, a platform that runs systems or is used by a product stays and is "
                    + "reported as an error). `dryRun` returns the same preview as validate and writes nothing. "
                    + "Invalid input answers 400 with every problem in `details`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more platforms", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyPlatformDefinitions(@PathVariable Long productId,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply platform definitions for product {} (mode {}, dry run {})", productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.PRODUCT_PLATFORM, productId, null, request);
        log.info("platform definitions applied for product {}: {}", productId, summary(result));
        return result;
    }

    @GetMapping("/api/v1/products/{productId}/platforms/{id}/definition")
    @Tag(name = "Platforms")
    @Operation(operationId = "getPlatformDefinition", summary = "Get one platform as JSON",
            description = "Returns one platform in the same deterministic JSON as the list, ready to edit and send back "
                    + "to the validate or apply call of this item.")
    @Errors(404)
    public JsonNode getPlatformDefinition(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get platform definition {} for product {}", id, productId);
        JsonNode result = service.one(Kind.PRODUCT_PLATFORM, productId, id);
        log.debug("returned platform definition {} for product {}", id, productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/platforms/{id}/definition/validate")
    @Tag(name = "Platforms")
    @Operation(operationId = "validatePlatformDefinition", summary = "Validate one platform JSON",
            description = "Checks an edited platform (one object) and reports what saving it changes. The item keeps "
                    + "its id, so the name may change too. Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One platform", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404})
    public DefinitionPreview validatePlatformDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate platform definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.PRODUCT_PLATFORM, productId, id, request);
        log.info("platform definition {} validated for product {}: {}", id, productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/platforms/{id}/definition")
    @Tag(name = "Platforms")
    @Operation(operationId = "applyPlatformDefinition", summary = "Save one platform from JSON",
            description = "Replaces the platform with the edited JSON (one object), keeping its id. Invalid input "
                    + "answers 400 with every problem in `details` and changes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One platform", value = ApiExamples.DEFINITION_PLATFORMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyPlatformDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply platform definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.PRODUCT_PLATFORM, productId, id, request);
        log.info("platform definition {} applied for product {}: {}", id, productId, summary(result));
        return result;
    }

    // ---- system (productId) ---------------------------------------------------------------------------------------

    @GetMapping("/api/v1/products/{productId}/systems/definitions")
    @Tag(name = "Systems")
    @Operation(operationId = "getSystemDefinitions", summary = "Get all systems as JSON",
            description = "Returns all systems of the product as one JSON list in the shape of the "
                    + "product definition schema: names "
                    + "instead of ids, no generated fields, a fixed key order. Paste it back into the matching "
                    + "validate or apply call unchanged and every item reports `unchanged`.")
    @Errors(404)
    public JsonNode getSystemDefinitions(@PathVariable Long productId) {
        log.info("get system definitions for product {}", productId);
        JsonNode result = service.all(Kind.SYSTEM, productId);
        log.debug("returned {} system definitions for product {}", result.size(), productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/systems/definitions/validate")
    @Tag(name = "Systems")
    @Operation(operationId = "validateSystemDefinitions", summary = "Validate systems JSON",
            description = "Checks one object or a list of systems against the product definition schema and the "
                    + "rules of the individual APIs, and reports what applying it would do: each item is `create`, "
                    + "`update` or `unchanged`, and in `mode` sync the ones the list leaves out are `delete`. Every "
                    + "problem is listed with its position, for example `[0].platform: Unknown platform 'x'`. "
                    + "Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more systems", value = ApiExamples.DEFINITION_SYSTEMS))))
    @Errors({400, 404})
    public DefinitionPreview validateSystemDefinitions(@PathVariable Long productId,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate system definitions for product {} (mode {}, dry run {})", productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.SYSTEM, productId, null, request);
        log.info("system definitions validated for product {}: {}", productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/systems/definitions")
    @Tag(name = "Systems")
    @Operation(operationId = "applySystemDefinitions", summary = "Apply systems JSON",
            description = "Creates or updates the listed systems by name, in one transaction: all of it or none. "
                    + "`mode` merge (default) keeps what the list does not mention; sync also deletes it, and needs "
                    + "`prune`: true, otherwise the call is refused with 400. Deletes follow the usual guards (a "
                    + "system in a workflow, a platform that runs systems or is used by a product stays and is "
                    + "reported as an error). `dryRun` returns the same preview as validate and writes nothing. "
                    + "Invalid input answers 400 with every problem in `details`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more systems", value = ApiExamples.DEFINITION_SYSTEMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applySystemDefinitions(@PathVariable Long productId,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply system definitions for product {} (mode {}, dry run {})", productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.SYSTEM, productId, null, request);
        log.info("system definitions applied for product {}: {}", productId, summary(result));
        return result;
    }

    @GetMapping("/api/v1/products/{productId}/systems/{id}/definition")
    @Tag(name = "Systems")
    @Operation(operationId = "getSystemDefinition", summary = "Get one system as JSON",
            description = "Returns one system in the same deterministic JSON as the list, ready to edit and send back "
                    + "to the validate or apply call of this item.")
    @Errors(404)
    public JsonNode getSystemDefinition(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get system definition {} for product {}", id, productId);
        JsonNode result = service.one(Kind.SYSTEM, productId, id);
        log.debug("returned system definition {} for product {}", id, productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/systems/{id}/definition/validate")
    @Tag(name = "Systems")
    @Operation(operationId = "validateSystemDefinition", summary = "Validate one system JSON",
            description = "Checks an edited system (one object) and reports what saving it changes. The item keeps "
                    + "its id, so the name may change too. Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One system", value = ApiExamples.DEFINITION_SYSTEMS))))
    @Errors({400, 404})
    public DefinitionPreview validateSystemDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate system definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.SYSTEM, productId, id, request);
        log.info("system definition {} validated for product {}: {}", id, productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/systems/{id}/definition")
    @Tag(name = "Systems")
    @Operation(operationId = "applySystemDefinition", summary = "Save one system from JSON",
            description = "Replaces the system with the edited JSON (one object), keeping its id. Invalid input "
                    + "answers 400 with every problem in `details` and changes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One system", value = ApiExamples.DEFINITION_SYSTEMS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applySystemDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply system definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.SYSTEM, productId, id, request);
        log.info("system definition {} applied for product {}: {}", id, productId, summary(result));
        return result;
    }

    // ---- workflow (productId) ---------------------------------------------------------------------------------------

    @GetMapping("/api/v1/products/{productId}/workflows/definitions")
    @Tag(name = "Workflows")
    @Operation(operationId = "getWorkflowDefinitions", summary = "Get all workflows as JSON",
            description = "Returns all workflows of the product as one JSON list in the shape of the "
                    + "product definition schema: names "
                    + "instead of ids, no generated fields, a fixed key order. Paste it back into the matching "
                    + "validate or apply call unchanged and every item reports `unchanged`.")
    @Errors(404)
    public JsonNode getWorkflowDefinitions(@PathVariable Long productId) {
        log.info("get workflow definitions for product {}", productId);
        JsonNode result = service.all(Kind.WORKFLOW, productId);
        log.debug("returned {} workflow definitions for product {}", result.size(), productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/workflows/definitions/validate")
    @Tag(name = "Workflows")
    @Operation(operationId = "validateWorkflowDefinitions", summary = "Validate workflows JSON",
            description = "Checks one object or a list of workflows against the product definition schema and the "
                    + "rules of the individual APIs, and reports what applying it would do: each item is `create`, "
                    + "`update` or `unchanged`, and in `mode` sync the ones the list leaves out are `delete`. Every "
                    + "problem is listed with its position, for example `[0].platform: Unknown platform 'x'`. "
                    + "Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more workflows", value = ApiExamples.DEFINITION_WORKFLOWS))))
    @Errors({400, 404})
    public DefinitionPreview validateWorkflowDefinitions(@PathVariable Long productId,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate workflow definitions for product {} (mode {}, dry run {})",
                productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.WORKFLOW, productId, null, request);
        log.info("workflow definitions validated for product {}: {}", productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/workflows/definitions")
    @Tag(name = "Workflows")
    @Operation(operationId = "applyWorkflowDefinitions", summary = "Apply workflows JSON",
            description = "Creates or updates the listed workflows by name, in one transaction: all of it or none. "
                    + "`mode` merge (default) keeps what the list does not mention; sync also deletes it, and needs "
                    + "`prune`: true, otherwise the call is refused with 400. Deletes follow the usual guards (a "
                    + "system in a workflow, a platform that runs systems or is used by a product stays and is "
                    + "reported as an error). `dryRun` returns the same preview as validate and writes nothing. "
                    + "Invalid input answers 400 with every problem in `details`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One or more workflows", value = ApiExamples.DEFINITION_WORKFLOWS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyWorkflowDefinitions(@PathVariable Long productId,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply workflow definitions for product {} (mode {}, dry run {})", productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.WORKFLOW, productId, null, request);
        log.info("workflow definitions applied for product {}: {}", productId, summary(result));
        return result;
    }

    @GetMapping("/api/v1/products/{productId}/workflows/{id}/definition")
    @Tag(name = "Workflows")
    @Operation(operationId = "getWorkflowDefinition", summary = "Get one workflow as JSON",
            description = "Returns one workflow in the same deterministic JSON as the list, ready to edit and send back "
                    + "to the validate or apply call of this item.")
    @Errors(404)
    public JsonNode getWorkflowDefinition(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get workflow definition {} for product {}", id, productId);
        JsonNode result = service.one(Kind.WORKFLOW, productId, id);
        log.debug("returned workflow definition {} for product {}", id, productId);
        return result;
    }

    @PostMapping("/api/v1/products/{productId}/workflows/{id}/definition/validate")
    @Tag(name = "Workflows")
    @Operation(operationId = "validateWorkflowDefinition", summary = "Validate one workflow JSON",
            description = "Checks an edited workflow (one object) and reports what saving it changes. The item keeps "
                    + "its id, so the name may change too. Writes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One workflow", value = ApiExamples.DEFINITION_WORKFLOWS))))
    @Errors({400, 404})
    public DefinitionPreview validateWorkflowDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                    @Valid @RequestBody DefinitionRequest request) {
        log.info("validate workflow definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.validate(Kind.WORKFLOW, productId, id, request);
        log.info("workflow definition {} validated for product {}: {}", id, productId, summary(result));
        return result;
    }

    @PutMapping("/api/v1/products/{productId}/workflows/{id}/definition")
    @Tag(name = "Workflows")
    @Operation(operationId = "applyWorkflowDefinition", summary = "Save one workflow from JSON",
            description = "Replaces the workflow with the edited JSON (one object), keeping its id. Invalid input "
                    + "answers 400 with every problem in `details` and changes nothing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One workflow", value = ApiExamples.DEFINITION_WORKFLOWS))))
    @Errors({400, 404, 409})
    public DefinitionPreview applyWorkflowDefinition(@PathVariable Long productId, @PathVariable Long id,
                                                 @Valid @RequestBody DefinitionRequest request) {
        log.info("apply workflow definition {} for product {} (mode {}, dry run {})",
                id, productId, request.mode(), request.dryRun());
        DefinitionPreview result = service.apply(Kind.WORKFLOW, productId, id, request);
        log.info("workflow definition {} applied for product {}: {}", id, productId, summary(result));
        return result;
    }

    /** One line of what a validate or apply call did: counts per action, errors and whether it was written. */
    private static String summary(DefinitionPreview preview) {
        return "valid " + preview.valid() + ", create " + count(preview, ChangeAction.CREATE) + ", update "
                + count(preview, ChangeAction.UPDATE) + ", unchanged " + count(preview, ChangeAction.UNCHANGED)
                + ", delete " + count(preview, ChangeAction.DELETE) + ", errors " + preview.errors().size()
                + ", applied " + preview.applied();
    }

    private static long count(DefinitionPreview preview, ChangeAction action) {
        return preview.items().stream().filter(item -> item.action() == action).count();
    }
}
