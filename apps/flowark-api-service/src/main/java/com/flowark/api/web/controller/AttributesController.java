package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.AttributesService;
import com.flowark.api.support.LogText;
import com.flowark.model.attributes.AttributeChangePlan;
import com.flowark.model.attributes.AttributeChangeSet;
import com.flowark.model.attributes.LogSampleRequest;
import com.flowark.model.attributes.LogSampleResult;
import com.flowark.model.attributes.SystemAttributeView;
import com.flowark.model.enums.AttributeRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}")
@Tag(name = "Attributes")
public class AttributesController {

    private final AttributesService service;

    public AttributesController(AttributesService service) {
        this.service = service;
    }

    @GetMapping("/systems/{systemId}/attributes")
    @Operation(operationId = "getSystemAttributes", summary = "Show every attribute that reaches a system",
            description = "For one system in one environment returns the stored values by layer (tool, environment, "
                    + "platform, product, system, workflow) with their status (`used`, `overridden`, "
                    + "`other_environment`), the merged fields with the layer that won, and the final query and link "
                    + "per tool entry and link kind. Pass `toolId` to look at one tool entry; pass `identifier` to "
                    + "see the query as it would be searched. Read-only: no tool is called. Fails with 400 when the "
                    + "system is not deployed in the environment or the region is not one of its platform locations."
                    + "\n\nExample: `GET /api/v1/products/1/systems/2/attributes?environmentId=3`")
    @Errors({400, 404})
    public SystemAttributeView system(@PathVariable Long productId, @PathVariable Long systemId,
                                      @RequestParam Long environmentId,
                                      @RequestParam(required = false) String region,
                                      @RequestParam(required = false) Long toolId,
                                      @RequestParam(required = false) Long workflowId,
                                      @RequestParam(required = false) AttributeRole identifierRole,
                                      @RequestParam(required = false) String identifier) {
        log.info("get attributes of system {} in environment {} for product {} (tool {}, workflow {}, region {})",
                systemId, environmentId, productId, toolId, workflowId, LogText.safe(region));
        SystemAttributeView view = service.systemView(productId, systemId, environmentId, region, toolId, workflowId,
                identifierRole, identifier);
        log.debug("attributes of system {} in environment {} for product {} resolved", systemId, environmentId,
                productId);
        return view;
    }

    @GetMapping("/attributes")
    @Operation(operationId = "getProductAttributes", summary = "Show what is common to every system",
            description = "Without a system: the values stored on the tool entries, the environment, the platforms "
                    + "and the product, and the merged result of the tool, environment and product layers. Use it to "
                    + "see what every search starts from. Pass `toolId` to narrow to one tool entry.\n\n"
                    + "Example: `GET /api/v1/products/1/attributes?environmentId=3`")
    @Errors({400, 404})
    public SystemAttributeView product(@PathVariable Long productId, @RequestParam Long environmentId,
                                       @RequestParam(required = false) String region,
                                       @RequestParam(required = false) Long toolId) {
        log.info("get common attributes in environment {} for product {} (tool {}, region {})", environmentId,
                productId, toolId, LogText.safe(region));
        SystemAttributeView view = service.productView(productId, toolId, environmentId, region);
        log.debug("common attributes in environment {} for product {} resolved", environmentId, productId);
        return view;
    }

    @PostMapping("/attributes/detect")
    @Operation(operationId = "detectAttributes", summary = "Learn attribute fields from a pasted sample",
            description = "Reads a pasted tool sample (an app log line, JSON, an NGINX or Apache access log, a "
                    + "Kubernetes prefix or a search query) and proposes the fields, what each means and where to "
                    + "save it. The rules are fixed (no AI): the same input gives the same output, nothing is stored "
                    + "and no tool is called. Every filter is optional; with a system chosen, application fields are "
                    + "proposed for that system and cluster fields for its platform. Fields that change with every "
                    + "request are `ignored`; uncertain ones are `confirm` with the reason. Save the confirmed "
                    + "fields with `POST /attributes/changes`. Fails with 400 when the sample is empty or over 64 KB.")
    @Errors({400, 404})
    public LogSampleResult detect(@PathVariable Long productId, @Valid @RequestBody LogSampleRequest request) {
        log.info("detect attribute fields from a pasted sample for product {}", productId);
        LogSampleResult result = service.detect(productId, request);
        log.info("attribute detection for product {} finished", productId);
        return result;
    }

    @PostMapping("/attributes/changes")
    @Operation(operationId = "saveAttributeChanges", summary = "Add, change or remove attribute fields on any object",
            description = "Applies a list of changes together to any objects of the product: each change sets or "
                    + "removes one field on a product, environment, platform, system, workflow or tool, bound to any "
                    + "tool, a tool type or one tool, optionally scoped to an environment and region. Nothing is "
                    + "written when any change is invalid; the plan lists each change (`create`, `update`, "
                    + "`unchanged`, `delete`) and the errors with JSON pointers. With `dryRun=true` the plan is "
                    + "returned and nothing is written.\n\nExample: `POST /api/v1/products/1/attributes/changes`")
    @Errors({400, 404})
    public AttributeChangePlan changes(@PathVariable Long productId, @RequestBody AttributeChangeSet request,
                                       @RequestParam(defaultValue = "false") boolean dryRun) {
        int requested = request.changes() == null ? 0 : request.changes().size();
        log.info("save {} attribute changes for product {} (dry run {})", requested, productId, dryRun);
        AttributeChangePlan plan = service.changes(productId, request, dryRun);
        log.info("attribute changes for product {} {}: {} items, {} errors", productId,
                dryRun ? "planned" : "saved", plan.items().size(), plan.errors().size());
        return plan;
    }
}
