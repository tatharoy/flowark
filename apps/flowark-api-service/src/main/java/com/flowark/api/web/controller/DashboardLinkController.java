package com.flowark.api.web.controller;

import com.flowark.api.service.DashboardLinkService;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.dashboardlink.DashboardLinkRequest;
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
public class DashboardLinkController {

    private final DashboardLinkService service;

    public DashboardLinkController(DashboardLinkService service) {
        this.service = service;
    }

    @GetMapping
    public List<DashboardLinkDto> list(@PathVariable Long productId,
                                       @RequestParam(required = false) Long systemId,
                                       @RequestParam(required = false) Long environmentId,
                                       @RequestParam(required = false) Long workflowId) {
        return service.list(productId, systemId, environmentId, workflowId);
    }

    @GetMapping("/{id}")
    public DashboardLinkDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DashboardLinkDto create(@PathVariable Long productId, @Valid @RequestBody DashboardLinkRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    public DashboardLinkDto update(@PathVariable Long productId, @PathVariable Long id,
                                   @Valid @RequestBody DashboardLinkRequest request) {
        return service.update(productId, id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }

    @PostMapping("/import/validate")
    public ImportValidationSummary validateImport(@PathVariable Long productId,
                                                  @RequestParam("file") MultipartFile file) throws IOException {
        return service.validateImport(productId, file.getOriginalFilename(), file.getBytes());
    }

    @PostMapping("/import")
    public ImportResult importLinks(@PathVariable Long productId, @RequestParam("file") MultipartFile file,
                                    @RequestParam(defaultValue = "skip") String duplicatePolicy) throws IOException {
        return service.importLinks(productId, file.getOriginalFilename(), file.getBytes(),
                SystemController.parsePolicy(duplicatePolicy));
    }
}
