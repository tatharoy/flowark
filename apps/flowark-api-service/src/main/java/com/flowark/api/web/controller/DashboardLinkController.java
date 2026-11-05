package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.DashboardLinkService;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.dashboardlink.DashboardLinkRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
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

@RestController
@RequestMapping("/api/v1/products/{productId}/dashboard-links")
@Tag(name = "Dashboard Links")
public class DashboardLinkController {

    private final DashboardLinkService service;

    public DashboardLinkController(DashboardLinkService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listDashboardLinks", summary = "List dashboard links",
            description = "Returns the registered dashboards ordered by system, environment, sortOrder and name. "
                    + "All filters are optional and can be combined. Not paged.\n\n"
                    + "Example: `GET /api/v1/products/1/dashboard-links?environmentId=3&workflowId=1`")
    @Errors(404)
    public List<DashboardLinkDto> list(@PathVariable Long productId,
                                       @RequestParam(required = false) Long systemId,
                                       @RequestParam(required = false) Long environmentId,
                                       @RequestParam(required = false) Long workflowId) {
        return service.list(productId, systemId, environmentId, workflowId);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getDashboardLink", summary = "Get a dashboard link",
            description = "Returns one dashboard link with the names of its system, environment, tool and workflow.")
    @Errors(404)
    public DashboardLinkDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createDashboardLink", summary = "Register a dashboard link",
            description = "Bookmarks an existing dashboard (APM board, Grafana board, status page) for a system in "
                    + "an environment. The system must run in that environment and the URL must be http(s). Tag it "
                    + "with a `workflowId` and it also appears in investigation results for that workflow. In "
                    + "workflow health tables (mode C) it is shown as the system's dashboard. The same URL cannot "
                    + "be registered twice for the same system and environment.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Workflow-tagged dashboard", value = ApiExamples.DASHBOARD_LINK))))
    @Errors({400, 404, 409})
    public DashboardLinkDto create(@PathVariable Long productId, @Valid @RequestBody DashboardLinkRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateDashboardLink", summary = "Update a dashboard link",
            description = "Replaces all fields of the link. Send the complete object.")
    @Errors({400, 404})
    public DashboardLinkDto update(@PathVariable Long productId, @PathVariable Long id,
                                   @Valid @RequestBody DashboardLinkRequest request) {
        return service.update(productId, id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteDashboardLink", summary = "Delete a dashboard link",
            description = "Removes the bookmark. The dashboard itself is not touched.")
    @Errors(404)
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }

    @PostMapping(value = "/import/validate", consumes = "multipart/form-data")
    @Operation(operationId = "validateDashboardLinkImport", summary = "Check a dashboard links file (dry run)",
            description = "Reads a .csv, .xlsx (also a Google Sheets export), .json or .yaml file and reports what "
                    + "an import would do without saving anything.\n\nColumns (header names are "
                    + "case-insensitive): `name`, `url`, `system` and `environment` (required; names of existing "
                    + "items), `tool`, `workflow`, `description` (optional).\n\n"
                    + "CSV example:\n```\nname,url,system,environment,workflow\n"
                    + "Latency,https://grafana.example.com/d/pay,Payment API,production,Create Payment\n```")
    @Errors({400, 404, 413})
    public ImportValidationSummary validateImport(@PathVariable Long productId,
                                                  @RequestParam("file") MultipartFile file) throws IOException {
        return service.validateImport(productId, file.getOriginalFilename(), file.getBytes());
    }

    @PostMapping(value = "/import", consumes = "multipart/form-data")
    @Operation(operationId = "importDashboardLinks", summary = "Import dashboard links from a file",
            description = "Imports the valid rows (same format as the dry run). Invalid rows are skipped and "
                    + "reported. Rows for a link that already exists (same system, environment and URL) are "
                    + "skipped (`duplicatePolicy=skip`, the default) or update the existing link "
                    + "(`duplicatePolicy=update`).")
    @Errors({400, 404, 413})
    public ImportResult importLinks(@PathVariable Long productId, @RequestParam("file") MultipartFile file,
                                    @RequestParam(defaultValue = "skip") String duplicatePolicy) throws IOException {
        return service.importLinks(productId, file.getOriginalFilename(), file.getBytes(),
                SystemController.parsePolicy(duplicatePolicy));
    }
}
