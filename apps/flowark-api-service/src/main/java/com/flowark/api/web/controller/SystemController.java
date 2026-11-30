package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.SystemService;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.common.PageResponse;
import com.flowark.model.enums.DuplicatePolicy;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.SystemRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/systems")
@Tag(name = "Systems")
public class SystemController {

    private final SystemService service;

    public SystemController(SystemService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "searchSystems", summary = "Search and list systems",
            description = "Returns a page of systems. All parameters are optional and can be combined: `q` matches "
                    + "part of the name case-insensitively, `type` filters by system type (for example "
                    + "`application`), `platformId` keeps systems on that platform, `team` keeps the systems owned by that team "
                    + "(the `owner` metadata, exact name, case-insensitive) and `environmentId` keeps "
                    + "systems whose platform exists in that environment. Sortable properties: `name`, `type`, "
                    + "`createdAt`.\n\n"
                    + "Example: `GET /api/v1/products/1/systems?q=pay&type=application&environmentId=3`")
    @Errors({400, 404})
    public PageResponse<SystemDto> search(@PathVariable Long productId,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(required = false) String type,
                                          @RequestParam(required = false) Long environmentId,
                                          @RequestParam(required = false) Long platformId,
                                          @RequestParam(required = false) String team,
                                          @ParameterObject
                                          @PageableDefault(size = 20, sort = "name", direction = Sort.Direction.ASC)
                                          Pageable pageable) {
        log.info("search systems for product {} (page {}, size {})", productId, pageable.getPageNumber(),
                pageable.getPageSize());
        PageResponse<SystemDto> page = service.search(productId, q, type, environmentId, platformId, team,
                Sorts.allow(pageable, Set.of("name", "type", "createdAt")));
        log.debug("found {} of {} systems for product {}", page.content().size(), page.totalElements(), productId);
        return page;
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getSystem", summary = "Get a system",
            description = "Returns one system with its platform, attributes, dashboards, metadata and the "
                    + "environments it is available in.")
    @Errors(404)
    public SystemDto get(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get system {} for product {}", id, productId);
        SystemDto system = service.get(productId, id);
        log.debug("found system {} on platform {} for product {}", LogText.safe(system.name()),
                LogText.safe(system.platformName()), productId);
        return system;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createSystem", summary = "Register a system",
            description = "Adds an application, database, broker or other component to the inventory. Name is "
                    + "unique within the product (case-insensitive). The system runs on exactly one platform "
                    + "(`platformId`) and is available in that platform's environments. `type` is a coarse "
                    + "lowercase category (`application`, `database`, `messaging`...); technology details such as "
                    + "owner, language, framework, version and repository go in `metadata`. To build search links "
                    + "the system names its tool in `attributes` (an entry with a `toolId`) together with the "
                    + "fields to search by; without it the product's default tool is used. "
                    + "`metadata.identifierField` (default `correlationId`) and `metadata.logIndex` are read when "
                    + "building links. Mark third-party services with `metadata.boundary: external`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = {
                            @ExampleObject(name = "Application on a platform", value = ApiExamples.SYSTEM_INTERNAL),
                            @ExampleObject(name = "External vendor", value = ApiExamples.SYSTEM_EXTERNAL)})))
    @Errors({400, 404, 409})
    public SystemDto create(@PathVariable Long productId, @Valid @RequestBody SystemRequest request) {
        log.info("create new system {} for product {}", LogText.safe(request.name()), productId);
        SystemDto created = service.create(productId, request);
        log.info("system {} (id {}) created successfully for product {}", LogText.safe(created.name()), created.id(),
                productId);
        return created;
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateSystem", summary = "Update a system",
            description = "Replaces all fields of the system. Workflows that use it show the new name and "
                    + "details automatically. Send the complete object.")
    @Errors({400, 404, 409})
    public SystemDto update(@PathVariable Long productId, @PathVariable Long id,
                            @Valid @RequestBody SystemRequest request) {
        log.info("update system {} for product {}", id, productId);
        SystemDto updated = service.update(productId, id, request);
        log.info("system {} (id {}) updated successfully for product {}", LogText.safe(updated.name()), id, productId);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteSystem", summary = "Delete a system",
            description = "Deletes a system with its attributes and dashboards. Refused with 409 while the system is part of "
                    + "any workflow; the error names those workflows in `details` so you know where to remove it "
                    + "first.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        log.info("delete system {} for product {}", id, productId);
        service.delete(productId, id);
        log.info("system {} deleted successfully for product {}", id, productId);
    }

    @PostMapping(value = "/import/validate", consumes = "multipart/form-data")
    @Operation(operationId = "validateSystemImport", summary = "Check a systems import file (dry run)",
            description = "Reads a .csv, .xlsx, .json or .yaml file and reports what an import would do, without "
                    + "saving anything: valid rows, rows with errors (with the reason) and duplicates.\n\n"
                    + "Columns (header names are case-insensitive): `name`, `type` and `platform` (required), "
                    + "`tool`, `description`, `owner`, `language`, `framework`, `version`, `repository`, `icon`, "
                    + "`logIndex`, `identifierField`, `boundary`. Platform and tool names must already exist.\n\n"
                    + "CSV example:\n```\nname,type,platform,tool,owner\n"
                    + "Payment API,application,Azure AKS cluster,Splunk,Payments\n```")
    @Errors({400, 404, 413})
    public ImportValidationSummary validateImport(@PathVariable Long productId,
                                                  @RequestParam("file") MultipartFile file) throws IOException {
        log.info("validate systems import file {} ({} bytes) for product {}", LogText.safe(file.getOriginalFilename()),
                file.getSize(), productId);
        ImportValidationSummary summary = service.validateImport(productId, file.getOriginalFilename(), file.getBytes());
        log.info("systems import file checked for product {}: {} rows, {} valid, {} duplicates, {} errors", productId,
                summary.totalRows(), summary.validRows(), summary.duplicateRows(), summary.errors().size());
        return summary;
    }

    @PostMapping(value = "/import", consumes = "multipart/form-data")
    @Operation(operationId = "importSystems", summary = "Import systems from a file",
            description = "Imports the valid rows of the file (same format as the dry run). Invalid rows are "
                    + "skipped and reported, never silently dropped. Rows whose name already exists are skipped "
                    + "(`duplicatePolicy=skip`, the default) or overwrite the existing system "
                    + "(`duplicatePolicy=update`). Run the dry run first to see the outcome.")
    @Errors({400, 404, 413})
    public ImportResult importSystems(@PathVariable Long productId, @RequestParam("file") MultipartFile file,
                                      @RequestParam(defaultValue = "skip") String duplicatePolicy)
            throws IOException {
        log.info("import systems from file {} ({} bytes) for product {}, duplicate policy {}",
                LogText.safe(file.getOriginalFilename()), file.getSize(), productId, LogText.safe(duplicatePolicy));
        ImportResult result = service.importSystems(productId, file.getOriginalFilename(), file.getBytes(),
                parsePolicy(duplicatePolicy));
        log.info("systems imported for product {}: {} imported, {} updated, {} skipped, {} errors", productId,
                result.imported(), result.updated(), result.skipped(), result.errors().size());
        return result;
    }

    static DuplicatePolicy parsePolicy(String value) {
        try {
            return DuplicatePolicy.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("duplicatePolicy must be skip or update");
        }
    }
}
