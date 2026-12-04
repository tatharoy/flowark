package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ProductScopeService;
import com.flowark.model.organization.ProductScopeDto;
import com.flowark.model.organization.ScopeItemRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The organization environments and tools a product uses. */
@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/scope")
@Tag(name = "Products")
public class ProductScopeController {

    private final ProductScopeService service;

    public ProductScopeController(ProductScopeService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "getProductScope", summary = "List what the product uses",
            description = "Returns every environment and tool of the product's organization, whether the product "
                    + "uses it, how many products use it, and the product's own attribute entries for it. Use it to "
                    + "build an 'environments and tools of this product' screen.")
    @Errors(404)
    public ProductScopeDto get(@PathVariable Long productId) {
        log.info("get what product {} uses", productId);
        ProductScopeDto scope = service.get(productId);
        log.debug("product {} scope has {} environments, {} tools and {} platforms", productId,
                scope.environments().size(), scope.tools().size(), scope.platforms().size());
        return scope;
    }

    @PutMapping("/environments/{environmentId}")
    @Operation(operationId = "useEnvironment", summary = "Use an organization environment",
            description = "Starts using the organization environment in the product, or replaces the product's own "
                    + "attribute entries for it. The body is optional; its `attributes` win over the organization's "
                    + "entries by field name, for this product only. Idempotent.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = false, content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Product index", value = ApiExamples.SCOPE_ITEM))))
    @Errors({400, 404})
    public ProductScopeDto useEnvironment(@PathVariable Long productId, @PathVariable Long environmentId,
                                          @Valid @RequestBody(required = false) ScopeItemRequest request) {
        log.info("use environment {} for product {}", environmentId, productId);
        ProductScopeDto scope = service.useEnvironment(productId, environmentId, request);
        log.info("product {} now uses environment {}", productId, environmentId);
        return scope;
    }

    @DeleteMapping("/environments/{environmentId}")
    @Operation(operationId = "stopUsingEnvironment", summary = "Stop using an environment",
            description = "Removes the environment from the product; the organization keeps it. Refused with 409 "
                    + "while a platform of the product lists it. Clears it as the default environment.")
    @Errors({404, 409})
    public ProductScopeDto stopUsingEnvironment(@PathVariable Long productId, @PathVariable Long environmentId) {
        log.info("stop using environment {} for product {}", environmentId, productId);
        ProductScopeDto scope = service.stopUsingEnvironment(productId, environmentId);
        log.info("product {} no longer uses environment {}", productId, environmentId);
        return scope;
    }

    @PutMapping("/tools/{toolId}")
    @Operation(operationId = "useTool", summary = "Use an organization tool",
            description = "Starts using the organization tool in the product, or replaces the product's own "
                    + "attribute entries for it (for example its own Splunk index). The body is optional. The first "
                    + "tool a product uses becomes its default tool. Idempotent.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = false, content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Product index", value = ApiExamples.SCOPE_ITEM))))
    @Errors({400, 404})
    public ProductScopeDto useTool(@PathVariable Long productId, @PathVariable Long toolId,
                                   @Valid @RequestBody(required = false) ScopeItemRequest request) {
        log.info("use tool {} for product {}", toolId, productId);
        ProductScopeDto scope = service.useTool(productId, toolId, request);
        log.info("product {} now uses tool {}", productId, toolId);
        return scope;
    }

    @DeleteMapping("/tools/{toolId}")
    @Operation(operationId = "stopUsingTool", summary = "Stop using a tool",
            description = "Removes the tool from the product; the organization keeps it. Refused with 409 while a "
                    + "platform, system, workflow or the product itself names the tool. Clears it as the default "
                    + "tool.")
    @Errors({404, 409})
    public ProductScopeDto stopUsingTool(@PathVariable Long productId, @PathVariable Long toolId) {
        log.info("stop using tool {} for product {}", toolId, productId);
        ProductScopeDto scope = service.stopUsingTool(productId, toolId);
        log.info("product {} no longer uses tool {}", productId, toolId);
        return scope;
    }

    @PutMapping("/platforms/{platformId}")
    @Operation(operationId = "usePlatform", summary = "Use an organization platform",
            description = "Starts using a shared organization platform in the product, or replaces the product's "
                    + "own attribute entries for it. The body is optional; its `attributes` win over the platform's "
                    + "entries by field name, for this product only. Idempotent. Private platforms are already "
                    + "the product's own.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = false, content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Product index", value = ApiExamples.SCOPE_ITEM))))
    @Errors({400, 404})
    public ProductScopeDto usePlatform(@PathVariable Long productId, @PathVariable Long platformId,
                                       @Valid @RequestBody(required = false) ScopeItemRequest request) {
        log.info("use platform {} for product {}", platformId, productId);
        ProductScopeDto scope = service.usePlatform(productId, platformId, request);
        log.info("product {} now uses platform {}", productId, platformId);
        return scope;
    }

    @DeleteMapping("/platforms/{platformId}")
    @Operation(operationId = "stopUsingPlatform", summary = "Stop using a platform",
            description = "Removes the shared platform from the product; the organization keeps it. Refused with "
                    + "409 while a system of the product runs on it, and for a private platform (delete that one "
                    + "instead).")
    @Errors({404, 409})
    public ProductScopeDto stopUsingPlatform(@PathVariable Long productId, @PathVariable Long platformId) {
        log.info("stop using platform {} for product {}", platformId, productId);
        ProductScopeDto scope = service.stopUsingPlatform(productId, platformId);
        log.info("product {} no longer uses platform {}", productId, platformId);
        return scope;
    }
}
