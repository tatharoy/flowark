package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.support.LogText;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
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

@Slf4j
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
            description = "Returns the organization environments this product uses, in the order they were "
                    + "created. Not paged. `GET /api/v1/products/{productId}/scope` also lists the ones it does not "
                    + "use.")
    @Errors(404)
    public List<EnvironmentDto> list(@PathVariable Long productId) {
        log.info("list environments for product {}", productId);
        List<EnvironmentDto> environments = service.list(productId);
        log.debug("listed {} environments for product {}", environments.size(), productId);
        return environments;
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getEnvironment", summary = "Get an environment",
            description = "Returns one environment the product uses.")
    @Errors(404)
    public EnvironmentDto get(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get environment {} for product {}", id, productId);
        EnvironmentDto environment = service.get(productId, id);
        log.debug("found environment {} for product {}", LogText.safe(environment.name()), productId);
        return environment;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createEnvironment", summary = "Create an environment",
            description = "Adds a deployment stage such as dev, staging or production to the product's "
                    + "organization and starts using it in the product. When the organization already has one with "
                    + "this name, the product starts using that one and the other fields are ignored; 409 when the "
                    + "product already uses it. Every investigation targets one environment. Set `multiRegion` when "
                    + "the environment runs in several regions.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Production", value = ApiExamples.ENVIRONMENT))))
    @Errors({400, 404, 409})
    public EnvironmentDto create(@PathVariable Long productId, @Valid @RequestBody EnvironmentRequest request) {
        log.info("create new environment {} for product {}", LogText.safe(request.name()), productId);
        EnvironmentDto created = service.create(productId, request);
        log.info("environment {} (id {}) created successfully for product {}", LogText.safe(created.name()),
                created.id(), productId);
        return created;
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateEnvironment", summary = "Update an environment",
            description = "Renames or relabels an environment the product uses. The environment belongs to the "
                    + "organization, so the change applies to every product that uses it. Send the complete object.")
    @Errors({400, 404, 409})
    public EnvironmentDto update(@PathVariable Long productId, @PathVariable Long id,
                                 @Valid @RequestBody EnvironmentRequest request) {
        log.info("update environment {} for product {}", id, productId);
        EnvironmentDto updated = service.update(productId, id, request);
        log.info("environment {} (id {}) updated successfully for product {}", LogText.safe(updated.name()), id,
                productId);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteEnvironment", summary = "Stop using an environment",
            description = "Removes the environment from the product; the organization keeps it (delete it there "
                    + "with `DELETE /api/v1/organizations/{organizationId}/environments/{id}`). Refused with 409 "
                    + "while a platform lists it. If it was the product's default environment, the default is "
                    + "cleared.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        log.info("stop using environment {} for product {}", id, productId);
        service.delete(productId, id);
        log.info("environment {} is no longer used by product {}", id, productId);
    }
}
