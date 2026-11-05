package com.flowark.api.web.controller;

import com.flowark.api.service.SystemService;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.common.PageResponse;
import com.flowark.model.enums.DuplicatePolicy;
import com.flowark.model.enums.SystemType;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.SystemRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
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

@RestController
@RequestMapping("/api/v1/products/{productId}/systems")
public class SystemController {

    private final SystemService service;

    public SystemController(SystemService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<SystemDto> search(@PathVariable Long productId,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(required = false) String type,
                                          @RequestParam(required = false) Long environmentId,
                                          @ParameterObject
                                          @PageableDefault(size = 20, sort = "name", direction = Sort.Direction.ASC)
                                          Pageable pageable) {
        return service.search(productId, q, parseType(type), environmentId,
                Sorts.allow(pageable, Set.of("name", "type", "team", "framework", "platform", "createdAt")));
    }

    @GetMapping("/{id}")
    public SystemDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SystemDto create(@PathVariable Long productId, @Valid @RequestBody SystemRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    public SystemDto update(@PathVariable Long productId, @PathVariable Long id,
                            @Valid @RequestBody SystemRequest request) {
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
    public ImportResult importSystems(@PathVariable Long productId, @RequestParam("file") MultipartFile file,
                                      @RequestParam(defaultValue = "skip") String duplicatePolicy)
            throws IOException {
        return service.importSystems(productId, file.getOriginalFilename(), file.getBytes(),
                parsePolicy(duplicatePolicy));
    }

    static DuplicatePolicy parsePolicy(String value) {
        try {
            return DuplicatePolicy.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("duplicatePolicy must be skip or update");
        }
    }

    private static SystemType parseType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        try {
            return SystemType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown system type " + type);
        }
    }
}
