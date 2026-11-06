package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.EnvironmentService;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "Environments")
public class EnvironmentController {

    private final EnvironmentService service;

    public EnvironmentController(EnvironmentService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listEnvironments", summary = "List environments",
            description = "Returns all environments of the product in the order they were created, so create "
                    + "dev, staging and production in that order. Not paged.")
    @Errors(404)
    public List<EnvironmentDto> list(@PathVariable Long productId) {
        return service.list(productId);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getEnvironment", summary = "Get an environment",
            description = "Returns one environment of the product.")
    @Errors(404)
    public EnvironmentDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createEnvironment", summary = "Create an environment",
            description = "Adds a deployment stage such as dev, staging or production. The name must be unique "
                    + "within the product (case-insensitive). Environments are required before you can register "
                    + "tool URLs, and every investigation targets one. Set `multiRegion` when the environment "
                    + "runs in several regions.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Production", value = ApiExamples.ENVIRONMENT))))
    @Errors({400, 404, 409})
    public EnvironmentDto create(@PathVariable Long productId, @Valid @RequestBody EnvironmentRequest request) {
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateEnvironment", summary = "Update an environment",
            description = "Renames or relabels an environment. Send the complete object.")
    @Errors({400, 404, 409})
    public EnvironmentDto update(@PathVariable Long productId, @PathVariable Long id,
                                 @Valid @RequestBody EnvironmentRequest request) {
        return service.update(productId, id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteEnvironment", summary = "Delete an environment",
            description = "Deletes an environment. Refused with 409 while a platform lists it. If "
                    + "it was the product's default environment, the default is cleared.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }
}
