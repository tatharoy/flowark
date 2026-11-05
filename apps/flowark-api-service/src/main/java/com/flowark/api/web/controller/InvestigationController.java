package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.InvestigationService;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
                    + "`missingLinks` with the reason. Dashboards tagged to the workflow are in "
                    + "`dashboardLinks`.\n"
                    + "* **B** - identifier only: `aggregatedLink` is one search across the product's primary "
                    + "tool. Fails with 400 when no tool is configured for the environment.\n"
                    + "* **C** - workflow and/or system only: `healthRows` has one row per system with its "
                    + "registered dashboard (or `hasDashboard: false` when none exists).\n\n"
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
        return service.investigate(productId, request);
    }
}
