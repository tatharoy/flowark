package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.AttributeAssistService;
import com.flowark.api.service.AttributeCheckService;
import com.flowark.api.service.AttributesService;
import com.flowark.api.support.LogText;
import com.flowark.model.attributes.AttributeAssistRequest;
import com.flowark.model.attributes.AttributeAssistResult;
import com.flowark.model.attributes.AttributeChangePlan;
import com.flowark.model.attributes.AttributeCheckRequest;
import com.flowark.model.attributes.AttributeCheckResult;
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
    private final AttributeCheckService checks;
    private final AttributeAssistService assistant;

    public AttributesController(AttributesService service, AttributeCheckService checks,
                                AttributeAssistService assistant) {
        this.service = service;
        this.checks = checks;
        this.assistant = assistant;
    }

    @PostMapping("/attributes/assist")
    @Operation(operationId = "assistAttributes", summary = "Ask the attributes assistant about a pasted log sample",
            description = "One turn of a short conversation. Send one log line (or a few) as the tool shows it, the "
                    + "environment it comes from (and the system and tool when known) and the questions answered so far "
                    + "in `history`. A small AI model reads it with the product's environments, platforms and systems and "
                    + "answers with what it understood and either `status: question` (one question, with options: what "
                    + "one line cannot tell, such as the cluster name in the other environments) or `status: proposal` "
                    + "(attribute changes for every platform and system the sample applies to, each with the name of the "
                    + "object). Nothing is saved: review the changes, then send them to `POST /attributes/changes`. No "
                    + "tool is read. `status: unavailable` with a `message` when the product is Links-Only, the agent "
                    + "service or its model is not set up, AI is off for the environment, or the monthly spend cap is "
                    + "reached; use `POST /attributes/detect` (no AI) then. The turn's `cost` counts against the cap. "
                    + "Ask again with the answer added to `history` (at most 10 exchanges; after 3 questions the "
                    + "assistant proposes).\n\nExample: `POST /api/v1/products/1/attributes/assist` with "
                    + "`{\"sample\": \"service=payment-svc env=dev kube_cluster_name=dev_aks\", \"environmentId\": 1}`")
    @Errors({400, 404})
    public AttributeAssistResult assist(@PathVariable Long productId, @Valid @RequestBody AttributeAssistRequest request) {
        log.info("attributes assistant for product {} in environment {} ({} earlier exchange(s))", productId,
                request.environmentId(), request.history() == null ? 0 : request.history().size());
        AttributeAssistResult result = assistant.assist(productId, request);
        log.debug("attributes assistant for product {} answered {} with {} change(s)", productId, result.status(),
                result.changes().size());
        return result;
    }

    @PostMapping("/systems/{systemId}/attributes/check")
    @Operation(operationId = "checkSystemAttributes", summary = "Check that a system's attributes find its logs",
            description = "Runs the log search Flowark builds from the system's attributes (the one shown as the final "
                    + "query, without an identifier) in each log tool that covers the system, through the tool's "
                    + "read-only connector, and says per tool whether records were found: `found`, `none`, `failed` "
                    + "(the tool refused the search; the message says why) or `not_checked` with the reason (the "
                    + "product is Links-Only, the agent service is not set up, reading is off for the environment, no "
                    + "connection is saved for the tool, or the tool is not Dynatrace, Datadog or Splunk). A system "
                    + "that is not deployed in the environment, or that no log tool covers, answers with an empty "
                    + "list and a message. One read of at most one row per tool, no AI model call, no cost; only "
                    + "counts come back, never a log record, and nothing is stored. Use it after loading a product "
                    + "to see which systems need their attributes corrected, instead of pasting a sample log per "
                    + "system. `windowMinutes` (5 to 10080, default 1440) is how far back to look.\n\n"
                    + "Example: `POST /api/v1/products/1/systems/2/attributes/check` with "
                    + "`{\"environmentId\": 3}`")
    @Errors({400, 404})
    public AttributeCheckResult check(@PathVariable Long productId, @PathVariable Long systemId,
                                      @Valid @RequestBody AttributeCheckRequest request) {
        log.info("check the attributes of system {} in environment {} for product {} (window {} min)", systemId,
                request.environmentId(), productId, request.windowMinutes());
        AttributeCheckResult result = checks.check(productId, systemId, request);
        log.debug("attributes of system {} checked in {} tool(s) for product {}", systemId, result.checks().size(),
                productId);
        return result;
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
