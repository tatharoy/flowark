package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.WorkflowService;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.PageResponse;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.topology.TopologyView;
import com.flowark.model.workflow.AiPromptTemplateDto;
import com.flowark.model.workflow.FavoriteRequest;
import com.flowark.model.workflow.TagsRequest;
import com.flowark.model.workflow.WorkflowDetailDto;
import com.flowark.model.workflow.WorkflowImportPreview;
import com.flowark.model.workflow.WorkflowImportRequest;
import com.flowark.model.workflow.WorkflowImportResult;
import com.flowark.model.workflow.WorkflowRequest;
import com.flowark.model.workflow.WorkflowSummaryDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Locale;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/workflows")
@Tag(name = "Workflows")
public class WorkflowController {

    private final WorkflowService service;

    public WorkflowController(WorkflowService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listWorkflows", summary = "List workflows",
            description = "Returns a page of workflow summaries. All parameters are optional and can be combined: "
                    + "`tag` (exact, case-insensitive), `favorite`, `entryMethod`, `entryType` (http, message, "
                    + "schedule...), and `search` (part of the name). "
                    + "Sortable properties: `name`, `entryMethod`, `entryEndpoint`, `favorite`, `createdAt`, "
                    + "`updatedAt`.\n\nExample: `GET /api/v1/products/1/workflows?favorite=true&tag=payments`")
    @Errors({400, 404})
    public PageResponse<WorkflowSummaryDto> list(@PathVariable Long productId,
                                                 @RequestParam(required = false) String tag,
                                                 @RequestParam(required = false) Boolean favorite,
                                                 @RequestParam(required = false) String entryMethod,
                                                 @RequestParam(required = false) String entryType,
                                                 @RequestParam(required = false) String search,
                                                 @ParameterObject
                                                 @PageableDefault(size = 20, sort = "name",
                                                         direction = Sort.Direction.ASC) Pageable pageable) {
        log.info("list workflows for product {} (page {}, size {})", productId, pageable.getPageNumber(),
                pageable.getPageSize());
        PageResponse<WorkflowSummaryDto> page = service.list(productId, tag, favorite, parseMethod(entryMethod),
                parseEntryType(entryType), search,
                Sorts.allow(pageable, Set.of("name", "entryMethod", "entryEndpoint", "favorite", "createdAt",
                        "updatedAt")));
        log.debug("listed {} of {} workflows for product {}", page.content().size(), page.totalElements(), productId);
        return page;
    }

    @GetMapping("/ai-prompt-template")
    @Operation(operationId = "getAiPromptTemplate", summary = "Get the AI extraction prompt",
            description = "Returns a prompt to copy into your own AI tool (ChatGPT, Claude, Copilot...) together "
                    + "with your code or architecture documentation. The AI replies with a JSON array of "
                    + "workflows; paste it into the import endpoints. Flowark itself never calls an AI.")
    @Errors(404)
    public AiPromptTemplateDto promptTemplate(@PathVariable Long productId) {
        log.info("get the AI extraction prompt for product {}", productId);
        return service.promptTemplate();
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getWorkflow", summary = "Get a workflow",
            description = "Returns the full workflow: entry point, systems in order, enriched connections, the "
                    + "saved canvas layout and `warnings` (for example connections without a correlation "
                    + "mapping).")
    @Errors(404)
    public WorkflowDetailDto get(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get workflow {} for product {}", id, productId);
        WorkflowDetailDto workflow = service.get(productId, id);
        log.debug("found workflow {} with {} systems and {} connections for product {}", LogText.safe(workflow.name()),
                workflow.systems().size(), workflow.connections().size(), productId);
        return workflow;
    }

    @GetMapping("/{id}/topology")
    @Operation(operationId = "getWorkflowTopology", summary = "Get the topology diagram data",
            description = "Returns nodes and directed edges ready to draw. The entry system is flagged with its "
                    + "method and endpoint, each edge says whether it has a correlation mapping, and node "
                    + "positions are the saved ones or, when none are saved, calculated automatically in columns "
                    + "by distance from the entry point. With `environmentId`, systems that are not deployed in that "
                    + "environment are flagged (`deployed: false`) and calls that do not happen there are left out.")
    @Errors(404)
    public TopologyView topology(@PathVariable Long productId, @PathVariable Long id,
                                 @io.swagger.v3.oas.annotations.Parameter(description = "Optional environment to draw "
                                         + "the topology for.", example = "3")
                                 @org.springframework.web.bind.annotation.RequestParam(required = false)
                                 Long environmentId) {
        log.info("get topology of workflow {} for product {} (environment {})", id, productId, environmentId);
        TopologyView view = service.topology(productId, id, environmentId);
        log.debug("built topology of workflow {} for product {}", id, productId);
        return view;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createWorkflow", summary = "Create a workflow",
            description = "Defines one API path through the system. Requirements: a unique name, an entry point "
                    + "whose system is one of `systemIds`, and at least one system. Connections must join systems "
                    + "of the workflow (not a system to itself) and be unique per from/to/protocol. A connection "
                    + "without a `correlationMapping` is allowed but returns a warning. Systems that are not in "
                    + "the inventory must be created first (`POST .../systems`).",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Create Payment", value = ApiExamples.WORKFLOW_CREATE))))
    @Errors({400, 404, 409})
    public WorkflowDetailDto create(@PathVariable Long productId, @Valid @RequestBody WorkflowRequest request) {
        log.info("create new workflow {} for product {}", LogText.safe(request.name()), productId);
        WorkflowDetailDto created = service.create(productId, request);
        log.info("workflow {} (id {}) created successfully for product {} with {} systems and {} connections",
                LogText.safe(created.name()), created.id(), productId, created.systems().size(),
                created.connections().size());
        return created;
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateWorkflow", summary = "Update a workflow",
            description = "Replaces name, description, entry point, favorite flag, tags, systems and connections. "
                    + "If you omit `connections`, existing connections are kept except those touching systems you "
                    + "removed. If you send `connections`, they replace the existing ones. Send the complete "
                    + "object.")
    @Errors({400, 404, 409})
    public WorkflowDetailDto update(@PathVariable Long productId, @PathVariable Long id,
                                    @Valid @RequestBody WorkflowRequest request) {
        log.info("update workflow {} for product {}", id, productId);
        WorkflowDetailDto updated = service.update(productId, id, request);
        log.info("workflow {} (id {}) updated successfully for product {}", LogText.safe(updated.name()), id,
                productId);
        return updated;
    }

    @PatchMapping("/{id}/favorite")
    @Operation(operationId = "setWorkflowFavorite", summary = "Mark or unmark a favorite",
            description = "Sets only the favorite flag. Favorites are listed first by clients for quick access.")
    @Errors(404)
    public WorkflowSummaryDto favorite(@PathVariable Long productId, @PathVariable Long id,
                                       @RequestBody FavoriteRequest request) {
        log.info("set favorite to {} on workflow {} for product {}", request.favorite(), id, productId);
        WorkflowSummaryDto summary = service.setFavorite(productId, id, request.favorite());
        log.info("favorite of workflow {} set to {} for product {}", id, request.favorite(), productId);
        return summary;
    }

    @PatchMapping("/{id}/tags")
    @Operation(operationId = "setWorkflowTags", summary = "Replace a workflow's tags",
            description = "Replaces the complete set of tags (send the tags you want to end up with).")
    @Errors({400, 404})
    public WorkflowSummaryDto tags(@PathVariable Long productId, @PathVariable Long id,
                                   @Valid @RequestBody TagsRequest request) {
        log.info("replace tags of workflow {} for product {}", id, productId);
        WorkflowSummaryDto summary = service.setTags(productId, id, request.tags());
        log.info("tags of workflow {} replaced for product {}, now {} tags", id, productId, summary.tags().size());
        return summary;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteWorkflow", summary = "Delete a workflow",
            description = "Deletes the workflow and its connections. Systems stay in the inventory. Dashboard "
                    + "links tagged to it are kept but lose the tag.")
    @Errors(404)
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        log.info("delete workflow {} for product {}", id, productId);
        service.delete(productId, id);
        log.info("workflow {} deleted successfully for product {}", id, productId);
    }

    @PostMapping("/import/validate")
    @Operation(operationId = "previewWorkflowImport", summary = "Preview a workflow import (dry run)",
            description = "Checks a JSON array of workflows without saving anything. For each workflow you get its "
                    + "method, endpoint, number of systems and connections, the systems that are **not in the "
                    + "inventory** (`missingSystems`) and other problems. Anything that is not a JSON array is "
                    + "rejected. Use this to let a user choose which workflows to import.\n\nThe array format is "
                    + "what the AI prompt template asks an AI tool to produce.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "One workflow", value = ApiExamples.WORKFLOW_IMPORT))))
    @Errors({400, 404})
    public WorkflowImportPreview validateImport(@PathVariable Long productId,
                                                @Valid @RequestBody WorkflowImportRequest request) {
        log.info("preview workflow import for product {}", productId);
        WorkflowImportPreview preview = service.previewImport(productId, request);
        log.info("previewed workflow import for product {}: {} workflows checked", productId, preview.total());
        return preview;
    }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "importWorkflows", summary = "Import workflows",
            description = "Creates the selected workflows (`selectedIndexes`; omit to import all). Systems are "
                    + "matched by name, case-insensitively, and are never created for you: a workflow that "
                    + "references an unknown system, has an invalid definition or reuses an existing name is "
                    + "returned in `rejected` with the reasons and the rest are still imported.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Import the first workflow",
                            value = ApiExamples.WORKFLOW_IMPORT))))
    @Errors({400, 404})
    public WorkflowImportResult importWorkflows(@PathVariable Long productId,
                                                @Valid @RequestBody WorkflowImportRequest request) {
        log.info("import workflows for product {}", productId);
        WorkflowImportResult result = service.importWorkflows(productId, request);
        log.info("workflows imported for product {}: {} created, {} rejected, {} systems created", productId,
                result.created().size(), result.rejected().size(), result.createdSystems().size());
        return result;
    }

    private static EntryType parseEntryType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return EntryType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown entry type " + value);
        }
    }

    private static HttpMethod parseMethod(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return HttpMethod.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown HTTP method " + value);
        }
    }
}
