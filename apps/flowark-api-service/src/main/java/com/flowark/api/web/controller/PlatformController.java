package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.PlatformService;
import com.flowark.api.support.LogText;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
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
@RequestMapping("/api/v1/products/{productId}/platforms")
@Tag(name = "Platforms")
public class PlatformController {

    private final PlatformService service;

    public PlatformController(PlatformService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listPlatforms", summary = "List platforms",
            description = "Returns all platforms of the product ordered by name. Not paged. A platform is where "
                    + "systems run: a cloud cluster, a SaaS service or an on-premise installation.")
    @Errors(404)
    public List<PlatformDto> list(@PathVariable Long productId) {
        log.info("list platforms for product {}", productId);
        List<PlatformDto> platforms = service.list(productId);
        log.debug("listed {} platforms for product {}", platforms.size(), productId);
        return platforms;
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getPlatform", summary = "Get a platform",
            description = "Returns one platform with its locations, environments, attributes and dashboards.")
    @Errors(404)
    public PlatformDto get(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get platform {} for product {}", id, productId);
        PlatformDto platform = service.get(productId, id);
        log.debug("found platform {} with {} locations for product {}", LogText.safe(platform.name()),
                platform.locations().size(), productId);
        return platform;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createPlatform", summary = "Create a platform",
            description = "Adds a platform that systems run on. A cloud platform needs a `provider`; other "
                    + "deployment models must not have one. `environmentIds` lists where the platform exists (empty "
                    + "means every environment) and systems on it are available in the same environments. "
                    + "`locations` are regions or data centres; at most one is the default and is used when an "
                    + "investigation passes no region. `attributes` hold the fields (per tool type or tool, "
                    + "environment and region) added to the search links of the platform's systems.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = {
                            @ExampleObject(name = "Azure AKS cluster", value = ApiExamples.PLATFORM_CLOUD),
                            @ExampleObject(name = "On-premise Linux", value = ApiExamples.PLATFORM_ON_PREM)})))
    @Errors({400, 404, 409})
    public PlatformDto create(@PathVariable Long productId, @Valid @RequestBody PlatformRequest request) {
        log.info("create new platform {} for product {}", LogText.safe(request.name()), productId);
        PlatformDto created = service.create(productId, request);
        log.info("platform {} (id {}) created successfully for product {}", LogText.safe(created.name()),
                created.id(), productId);
        return created;
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updatePlatform", summary = "Update a platform",
            description = "Replaces all fields of the platform. Send the complete object.")
    @Errors({400, 404, 409})
    public PlatformDto update(@PathVariable Long productId, @PathVariable Long id,
                              @Valid @RequestBody PlatformRequest request) {
        log.info("update platform {} for product {}", id, productId);
        PlatformDto updated = service.update(productId, id, request);
        log.info("platform {} (id {}) updated successfully for product {}", LogText.safe(updated.name()), id,
                productId);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deletePlatform", summary = "Delete a platform",
            description = "Deletes a platform. Refused with 409 while systems run on it; the error names those "
                    + "systems in `details`.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        log.info("delete platform {} for product {}", id, productId);
        service.delete(productId, id);
        log.info("platform {} deleted successfully for product {}", id, productId);
    }
}
