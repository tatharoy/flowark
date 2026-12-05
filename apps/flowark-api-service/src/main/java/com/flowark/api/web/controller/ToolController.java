package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ToolService;
import com.flowark.api.support.LogText;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolRequest;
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
@RequestMapping("/api/v1/products/{productId}/tools")
@Tag(name = "Tools")
public class ToolController {

    private final ToolService service;

    public ToolController(ToolService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listTools", summary = "List tools",
            description = "Returns the organization tools this product uses, ordered by name, each with its base "
                    + "URL per environment. Not paged. `GET /api/v1/products/{productId}/scope` also lists the ones "
                    + "it does not use.")
    @Errors(404)
    public List<ToolDto> list(@PathVariable Long productId) {
        log.info("list tools for product {}", productId);
        List<ToolDto> tools = service.list(productId);
        log.debug("listed {} tools for product {}", tools.size(), productId);
        return tools;
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getTool", summary = "Get a tool",
            description = "Returns one tool with its settings and the base URL it has in each environment.")
    @Errors(404)
    public ToolDto get(@PathVariable Long productId, @PathVariable Long id) {
        log.info("get tool {} for product {}", id, productId);
        ToolDto tool = service.get(productId, id);
        log.debug("found tool {} (vendor {}) for product {}", LogText.safe(tool.name()), LogText.safe(tool.vendor()),
                productId);
        return tool;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createTool", summary = "Create a tool",
            description = "Registers a monitoring tool. The `vendor` picks the built-in adapter that builds search "
                    + "links (splunk, datadog, elk, dynatrace, grafana, cloudwatch). For anything else use "
                    + "`custom` and give a `searchUrlTemplate`. List a `baseUrl` per environment: an environment "
                    + "without one produces no links for this tool. The first tool you create becomes the "
                    + "product's default tool. The tool is created in the product's organization; when the "
                    + "organization already has one with this name, the product starts using that one and the other "
                    + "fields are ignored (409 when the product already uses it).\n\nTemplate tokens: `{{base_url}}`, `{{index}}`, "
                    + "`{{identifier_field}}`, `{{correlation_id}}`, `{{time_from}}`, `{{time_to}}`, "
                    + "`{{time_from_epoch}}`, `{{time_to_epoch}}`, `{{environment}}`, `{{system_name}}`, plus "
                    + "anything you define in `variables`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = {
                            @ExampleObject(name = "Splunk", value = ApiExamples.TOOL_SPLUNK),
                            @ExampleObject(name = "Custom tool with a search template",
                                    value = ApiExamples.TOOL_CUSTOM)})))
    @Errors({400, 404, 409})
    public ToolDto create(@PathVariable Long productId, @Valid @RequestBody ToolRequest request) {
        log.info("create new tool {} (vendor {}) for product {}", LogText.safe(request.name()),
                LogText.safe(request.vendor()), productId);
        ToolDto created = service.create(productId, request);
        log.info("tool {} (id {}) created successfully for product {}", LogText.safe(created.name()), created.id(),
                productId);
        return created;
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateTool", summary = "Update a tool",
            description = "Replaces the tool's settings and its list of environment base URLs. Environments you "
                    + "leave out lose their URL. The tool belongs to the organization, so the change applies to every "
                    + "product that uses it. Send the complete object.")
    @Errors({400, 404, 409})
    public ToolDto update(@PathVariable Long productId, @PathVariable Long id,
                          @Valid @RequestBody ToolRequest request) {
        log.info("update tool {} for product {}", id, productId);
        ToolDto updated = service.update(productId, id, request);
        log.info("tool {} (id {}) updated successfully for product {}", LogText.safe(updated.name()), id, productId);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteTool", summary = "Stop using a tool",
            description = "Removes the tool from the product; the organization keeps it (delete it there with "
                    + "`DELETE /api/v1/organizations/{organizationId}/tools/{id}`). Refused with 409 while a platform, "
                    + "system, workflow or the product names it. If it was the default tool, the default is cleared.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        log.info("stop using tool {} for product {}", id, productId);
        service.delete(productId, id);
        log.info("tool {} is no longer used by product {}", id, productId);
    }
}
