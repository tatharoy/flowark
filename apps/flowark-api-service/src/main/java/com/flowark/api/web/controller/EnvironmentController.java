package com.flowark.api.web.controller;

import com.flowark.api.service.EnvironmentService;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products/{productId}/environments")
public class EnvironmentController {

    private final EnvironmentService service;

    public EnvironmentController(EnvironmentService service) {
        this.service = service;
    }

    @GetMapping
    public List<EnvironmentDto> list(@PathVariable Long productId) {
        return service.list(productId);
    }

    @GetMapping("/{id}")
    public EnvironmentDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EnvironmentDto create(@PathVariable Long productId, @Valid @RequestBody EnvironmentRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    public EnvironmentDto update(@PathVariable Long productId, @PathVariable Long id,
                                 @Valid @RequestBody EnvironmentRequest request) {
        return service.update(productId, id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }
}
