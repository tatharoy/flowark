package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ToolService;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolRequest;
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
@RequestMapping("/api/v1/products/{productId}/tools")
@Tag(name = "Tools")
public class ToolController {

    private final ToolService service;

    public ToolController(ToolService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listTools", summary = "List tools",
            description = "Returns all tools of the product ordered by name, each with its base URL per "
                    + "environment. Not paged.")
    @Errors(404)
    public List<ToolDto> list(@PathVariable Long productId) {
        return service.list(productId);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getTool", summary = "Get a tool",
            description = "Returns one tool with its settings and the base URL it has in each environment.")
    @Errors(404)
    public ToolDto get(@PathVariable Long productId, @PathVariable Long id) {
        return service.get(productId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createTool", summary = "Create a tool",
            description = "Registers a monitoring tool. The `vendor` picks the built-in adapter that builds search "
                    + "links (splunk, datadog, elk, dynatrace, grafana, cloudwatch). For anything else use "
                    + "`custom` and give a `searchUrlTemplate`. List a `baseUrl` per environment: an environment "
                    + "without one produces no links for this tool. The first tool you create becomes the "
                    + "product's primary tool.\n\nTemplate tokens: `{{base_url}}`, `{{index}}`, "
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
        return service.create(productId, request);
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateTool", summary = "Update a tool",
            description = "Replaces the tool's settings and its list of environment base URLs. Environments you "
                    + "leave out lose their URL. Send the complete object.")
    @Errors({400, 404, 409})
    public ToolDto update(@PathVariable Long productId, @PathVariable Long id,
                          @Valid @RequestBody ToolRequest request) {
        return service.update(productId, id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteTool", summary = "Delete a tool",
            description = "Deletes a tool. Refused with 409 while systems or dashboard links use it. If it was "
                    + "the primary tool, the primary tool is cleared.")
    @Errors({404, 409})
    public void delete(@PathVariable Long productId, @PathVariable Long id) {
        service.delete(productId, id);
    }
}
