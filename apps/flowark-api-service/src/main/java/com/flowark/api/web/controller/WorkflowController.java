package com.flowark.api.web.controller;

import com.flowark.api.service.WorkflowService;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.PageResponse;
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
import jakarta.validation.Valid;
import java.util.Locale;
import java.util.Set;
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

@RestController
@RequestMapping("/api/v1/products/{productId}/workflows")
public class WorkflowController {

    private final WorkflowService service;

    public WorkflowController(WorkflowService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<WorkflowSummaryDto> list(@PathVariable Long productId,
                                                 @RequestParam(required = false) String tag,
                                                 @RequestParam(required = false) Boolean favorite,
                                                 @RequestParam(required = false) String entryMethod,
                                                 @RequestParam(required = false) String search,
                                                 @ParameterObject
                                                 @PageableDefault(size = 20, sort = "name",
                                                         direction = Sort.Direction.ASC) Pageable pageable) {
        return service.list(productId, tag, favorite, parseMethod(entryMethod), search,
                Sorts.allow(pageable, Set.of("name", "entryMethod", "entryEndpoint", "favorite", "createdAt",
                        "updatedAt")));
    }

    @GetMapping("/ai-prompt-template")
    public AiPromptTemplateDto promptTemplate(@PathVariable Long productId) {
        return service.promptTemplate();
    }

    @GetMapping("/{id}")
    public WorkflowDetailDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @GetMapping("/{id}/topology")
    public TopologyView topology(@PathVariable Long productId, @PathVariable Long id) {
        return service.topology(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkflowDetailDto create(@PathVariable Long productId, @Valid @RequestBody WorkflowRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    public WorkflowDetailDto update(@PathVariable Long productId, @PathVariable Long id,
                                    @Valid @RequestBody WorkflowRequest request) {
        return service.update(productId, id, request);
    }

    @PatchMapping("/{id}/favorite")
    public WorkflowSummaryDto favorite(@PathVariable Long productId, @PathVariable Long id,
                                       @RequestBody FavoriteRequest request) {
        return service.setFavorite(productId, id, request.favorite());
    }

    @PatchMapping("/{id}/tags")
    public WorkflowSummaryDto tags(@PathVariable Long productId, @PathVariable Long id,
                                   @Valid @RequestBody TagsRequest request) {
        return service.setTags(productId, id, request.tags());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }

    @PostMapping("/import/validate")
    public WorkflowImportPreview validateImport(@PathVariable Long productId,
                                                @Valid @RequestBody WorkflowImportRequest request) {
        return service.previewImport(productId, request);
    }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkflowImportResult importWorkflows(@PathVariable Long productId,
                                                @Valid @RequestBody WorkflowImportRequest request) {
        return service.importWorkflows(productId, request);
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
