package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.InvestigationService;
import com.flowark.api.support.LogText;
import com.flowark.model.context.ContextPreview;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
@RequestMapping("/api/v1/products/{productId}/investigations")
@Tag(name = "Investigations")
public class InvestigationController {

    private final InvestigationService service;

    public InvestigationController(InvestigationService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(operationId = "investigate", summary = "Investigate a transaction or workflow",
            description = "Finds where data went by building deep links into your monitoring tools. Flowark is "
                    + "read-only: it never calls those tools, it only generates the links. Results are "
                    + "returned immediately and not stored.\n\n"
                    + "Send at least one of `identifier`, `workflowId` or `systemId`, plus the mandatory "
                    + "`environmentId`. The `mode` in the response depends on what you sent:\n\n"
                    + "* **A** - identifier + workflow and/or system: `links` has one deep link per system, each "
                    + "with a `loginUrl` (open it first to sign in). Systems that cannot be linked are in "
                    + "`missingLinks` with the reason. A system covered by several tools gets one link per tool. "
                    + "Each link carries the attribute fields it was built from in `context` and the filter text in "
                    + "`filters`. Static dashboards of the systems, platforms, workflow and product are in "
                    + "`dashboards`.\n"
                    + "* **B** - identifier only: `aggregatedLink` is one search across the product's default "
                    + "tool using product-level fields. Fails with 400 when no tool is configured for the "
                    + "environment.\n"
                    + "* **C** - workflow and/or system only: `healthRows` has one row per system with its "
                    + "registered dashboard (or `hasDashboard: false` when none exists).\n\n"
                    + "For a multi-region environment pass `region` (a location of the system's platform); "
                    + "without it the platform's default location is used. `excludeFields` leaves attribute "
                    + "fields out of the query for this run.\n\n"
                    + "`timeFrom` / `timeTo` are optional and default to the last hour. When both a workflow and "
                    + "a system are given, the system must belong to the workflow and only it is investigated.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = {
                            @ExampleObject(name = "Mode A - identifier in a workflow",
                                    value = ApiExamples.INVESTIGATION_A),
                            @ExampleObject(name = "Mode B - identifier only",
                                    value = ApiExamples.INVESTIGATION_B),
                            @ExampleObject(name = "Mode C - workflow health",
                                    value = ApiExamples.INVESTIGATION_C)})))
    @Errors({400, 404})
    public InvestigationResult investigate(@PathVariable Long productId,
                                           @Valid @RequestBody InvestigationRequest request) {
        log.info("investigate product {} in environment {} (workflow {}, system {}, region {}), "
                        + "identifier given: {}", productId, request.environmentId(), request.workflowId(),
                request.systemId(), LogText.safe(request.region()),
                request.identifier() != null && !request.identifier().isBlank());
        InvestigationResult result = service.investigate(productId, request);
        log.info("investigation of product {} done in mode {}: {} links, {} missing links, {} health rows",
                productId, result.mode(), count(result.links()) + (result.aggregatedLink() == null ? 0 : 1),
                count(result.missingLinks()), count(result.healthRows()));
        return result;
    }

    private static int count(List<?> list) {
        return list == null ? 0 : list.size();
    }

    @GetMapping("/context")
    @Operation(operationId = "previewContext", summary = "Preview the search context of a system",
            description = "Shows, without building a link, which tools cover a system in an environment and which "
                    + "attribute fields each would be searched with. Every field names the layer it came from "
                    + "(environment, platform, product, system or workflow) and the response lists warnings such "
                    + "as conflicting values or a missing default region. Use it to check a configuration.\n\n"
                    + "Example: `GET /api/v1/products/1/investigations/context?systemId=3&environmentId=3&region=eastus`")
    @Errors({400, 404})
    public List<ContextPreview> context(@PathVariable Long productId,
                                        @RequestParam Long systemId,
                                        @RequestParam Long environmentId,
                                        @RequestParam(required = false) String region,
                                        @RequestParam(required = false) Long workflowId) {
        log.info("preview context of system {} in environment {} for product {} (workflow {}, region {})",
                systemId, environmentId, productId, workflowId, LogText.safe(region));
        List<ContextPreview> previews = service.preview(productId, systemId, environmentId, region, workflowId);
        log.debug("previewed {} tool contexts of system {} for product {}", previews.size(), systemId, productId);
        return previews;
    }
}
