package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.service.OrganizationService;
import com.flowark.api.service.PlatformService;
import com.flowark.api.service.ToolService;
import com.flowark.api.support.LogText;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.organization.OrganizationDto;
import com.flowark.model.organization.OrganizationRequest;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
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

/** Organizations and the environments and tools they own. */
@Slf4j
@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationController {

    private static final String ENVIRONMENTS = "/{organizationId}/environments";
    private static final String TOOLS = "/{organizationId}/tools";
    private static final String PLATFORMS = "/{organizationId}/platforms";

    private final OrganizationService organizations;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final PlatformService platforms;

    public OrganizationController(OrganizationService organizations, EnvironmentService environments,
                                  ToolService tools, PlatformService platforms) {
        this.platforms = platforms;
        this.organizations = organizations;
        this.environments = environments;
        this.tools = tools;
    }

    // ---- organizations ------------------------------------------------------------------------------------------

    @GetMapping
    @Tag(name = "Organizations")
    @Operation(operationId = "listOrganizations", summary = "List organizations",
            description = "Returns every organization ordered by name, with how many products, environments and "
                    + "tools each has. Not paged.\n\nExample: `GET /api/v1/organizations`")
    public List<OrganizationDto> list() {
        log.info("list organizations");
        List<OrganizationDto> result = organizations.list();
        log.debug("listed {} organizations", result.size());
        return result;
    }

    @GetMapping("/{organizationId}")
    @Tag(name = "Organizations")
    @Operation(operationId = "getOrganization", summary = "Get an organization",
            description = "Returns one organization with its product, environment and tool counts.")
    @Errors(404)
    public OrganizationDto get(@PathVariable Long organizationId) {
        log.info("get organization {}", organizationId);
        OrganizationDto result = organizations.get(organizationId);
        log.debug("organization {} is {}", organizationId, LogText.safe(result.name()));
        return result;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Tag(name = "Organizations")
    @Operation(operationId = "createOrganization", summary = "Create an organization",
            description = "Creates an organization: the company or unit that runs Flowark for its products. Define "
                    + "its environments and tools next, then create products with this `organizationId`. The name "
                    + "must be unique (case-insensitive).",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Organization", value = ApiExamples.ORGANIZATION))))
    @Errors({400, 409})
    public OrganizationDto create(@Valid @RequestBody OrganizationRequest request) {
        log.info("create organization {}", LogText.safe(request.name()));
        OrganizationDto created = organizations.create(request);
        log.info("organization {} (id {}) created", LogText.safe(created.name()), created.id());
        return created;
    }

    @PutMapping("/{organizationId}")
    @Tag(name = "Organizations")
    @Operation(operationId = "updateOrganization", summary = "Update an organization",
            description = "Renames an organization or changes its description and metadata. Send the complete "
                    + "object.")
    @Errors({400, 404, 409})
    public OrganizationDto update(@PathVariable Long organizationId, @Valid @RequestBody OrganizationRequest request) {
        log.info("update organization {} to name {}", organizationId, LogText.safe(request.name()));
        OrganizationDto updated = organizations.update(organizationId, request);
        log.info("organization {} (id {}) updated", LogText.safe(updated.name()), updated.id());
        return updated;
    }

    @DeleteMapping("/{organizationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Tag(name = "Organizations")
    @Operation(operationId = "deleteOrganization", summary = "Delete an organization",
            description = "Deletes an empty organization. Refused with 409 while it still has products, "
                    + "environments or tools.")
    @Errors({404, 409})
    public void delete(@PathVariable Long organizationId) {
        log.info("delete organization {}", organizationId);
        organizations.delete(organizationId);
        log.info("organization {} deleted", organizationId);
    }

    // ---- environments -------------------------------------------------------------------------------------------

    @GetMapping(ENVIRONMENTS)
    @Tag(name = "Environments")
    @Operation(operationId = "listOrganizationEnvironments", summary = "List the organization's environments",
            description = "Returns every environment of the organization in creation order, with the ids of the "
                    + "products that use each one (`productIds`). Not paged.")
    @Errors(404)
    public List<EnvironmentDto> listEnvironments(@PathVariable Long organizationId) {
        log.info("list environments of organization {}", organizationId);
        List<EnvironmentDto> result = environments.listInOrganization(organizationId);
        log.debug("listed {} environments of organization {}", result.size(), organizationId);
        return result;
    }

    @GetMapping(ENVIRONMENTS + "/{id}")
    @Tag(name = "Environments")
    @Operation(operationId = "getOrganizationEnvironment", summary = "Get an organization environment",
            description = "Returns one environment of the organization and the products that use it.")
    @Errors(404)
    public EnvironmentDto getEnvironment(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("get environment {} of organization {}", id, organizationId);
        EnvironmentDto result = environments.getInOrganization(organizationId, id);
        log.debug("environment {} of organization {} is {}", id, organizationId, LogText.safe(result.name()));
        return result;
    }

    @PostMapping(ENVIRONMENTS)
    @ResponseStatus(HttpStatus.CREATED)
    @Tag(name = "Environments")
    @Operation(operationId = "createOrganizationEnvironment", summary = "Create an organization environment",
            description = "Adds a deployment stage (dev, staging, production) that every product of the "
                    + "organization can use. The name must be unique within the organization (case-insensitive). "
                    + "No product uses it yet: add it to a product with "
                    + "`PUT /api/v1/products/{productId}/scope/environments/{id}`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Production", value = ApiExamples.ENVIRONMENT))))
    @Errors({400, 404, 409})
    public EnvironmentDto createEnvironment(@PathVariable Long organizationId,
                                            @Valid @RequestBody EnvironmentRequest request) {
        log.info("create environment {} for organization {}", LogText.safe(request.name()), organizationId);
        EnvironmentDto created = environments.createInOrganization(organizationId, request);
        log.info("environment {} (id {}) created for organization {}",
                LogText.safe(created.name()), created.id(), organizationId);
        return created;
    }

    @PutMapping(ENVIRONMENTS + "/{id}")
    @Tag(name = "Environments")
    @Operation(operationId = "updateOrganizationEnvironment", summary = "Update an organization environment",
            description = "Changes the environment for every product that uses it. Send the complete object.")
    @Errors({400, 404, 409})
    public EnvironmentDto updateEnvironment(@PathVariable Long organizationId, @PathVariable Long id,
                                            @Valid @RequestBody EnvironmentRequest request) {
        log.info("update environment {} of organization {}", id, organizationId);
        EnvironmentDto updated = environments.updateInOrganization(organizationId, id, request);
        log.info("environment {} (id {}) updated for organization {}",
                LogText.safe(updated.name()), updated.id(), organizationId);
        return updated;
    }

    @DeleteMapping(ENVIRONMENTS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Tag(name = "Environments")
    @Operation(operationId = "deleteOrganizationEnvironment", summary = "Delete an organization environment",
            description = "Deletes the environment. Refused with 409 while any product uses it; `details` names "
                    + "the products.")
    @Errors({404, 409})
    public void deleteEnvironment(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("delete environment {} of organization {}", id, organizationId);
        environments.deleteInOrganization(organizationId, id);
        log.info("environment {} deleted from organization {}", id, organizationId);
    }

    // ---- tools --------------------------------------------------------------------------------------------------

    @GetMapping(TOOLS)
    @Tag(name = "Tools")
    @Operation(operationId = "listOrganizationTools", summary = "List the organization's tools",
            description = "Returns every tool of the organization ordered by name, with the ids of the products "
                    + "that use each one (`productIds`). Not paged.")
    @Errors(404)
    public List<ToolDto> listTools(@PathVariable Long organizationId) {
        log.info("list tools of organization {}", organizationId);
        List<ToolDto> result = tools.listInOrganization(organizationId);
        log.debug("listed {} tools of organization {}", result.size(), organizationId);
        return result;
    }

    @GetMapping(TOOLS + "/{id}")
    @Tag(name = "Tools")
    @Operation(operationId = "getOrganizationTool", summary = "Get an organization tool",
            description = "Returns one tool of the organization and the products that use it.")
    @Errors(404)
    public ToolDto getTool(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("get tool {} of organization {}", id, organizationId);
        ToolDto result = tools.getInOrganization(organizationId, id);
        log.debug("tool {} of organization {} is {}", id, organizationId, LogText.safe(result.name()));
        return result;
    }

    @PostMapping(TOOLS)
    @ResponseStatus(HttpStatus.CREATED)
    @Tag(name = "Tools")
    @Operation(operationId = "createOrganizationTool", summary = "Create an organization tool",
            description = "Registers a monitoring or logging tool once for the whole organization, with its "
                    + "address per organization environment. The name must be unique within the organization. "
                    + "Add it to a product with `PUT /api/v1/products/{productId}/scope/tools/{id}`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Splunk", value = ApiExamples.TOOL_SPLUNK))))
    @Errors({400, 404, 409})
    public ToolDto createTool(@PathVariable Long organizationId, @Valid @RequestBody ToolRequest request) {
        log.info("create tool {} for organization {}", LogText.safe(request.name()), organizationId);
        ToolDto created = tools.createInOrganization(organizationId, request);
        log.info("tool {} (id {}) created for organization {}",
                LogText.safe(created.name()), created.id(), organizationId);
        return created;
    }

    @PutMapping(TOOLS + "/{id}")
    @Tag(name = "Tools")
    @Operation(operationId = "updateOrganizationTool", summary = "Update an organization tool",
            description = "Changes the tool (vendor, addresses, links, attributes) for every product that uses it. "
                    + "Send the complete object.")
    @Errors({400, 404, 409})
    public ToolDto updateTool(@PathVariable Long organizationId, @PathVariable Long id,
                              @Valid @RequestBody ToolRequest request) {
        log.info("update tool {} of organization {}", id, organizationId);
        ToolDto updated = tools.updateInOrganization(organizationId, id, request);
        log.info("tool {} (id {}) updated for organization {}",
                LogText.safe(updated.name()), updated.id(), organizationId);
        return updated;
    }

    @DeleteMapping(TOOLS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Tag(name = "Tools")
    @Operation(operationId = "deleteOrganizationTool", summary = "Delete an organization tool",
            description = "Deletes the tool. Refused with 409 while any product uses it; `details` names the "
                    + "products.")
    @Errors({404, 409})
    public void deleteTool(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("delete tool {} of organization {}", id, organizationId);
        tools.deleteInOrganization(organizationId, id);
        log.info("tool {} deleted from organization {}", id, organizationId);
    }

    // ---- platforms ----------------------------------------------------------------------------------------------

    @GetMapping(PLATFORMS)
    @Tag(name = "Platforms")
    @Operation(operationId = "listOrganizationPlatforms", summary = "List the organization's shared platforms",
            description = "Returns the platforms the organization shares, ordered by name, with the ids of the "
                    + "products that use each one (`productIds`). Platforms private to one product are not listed. "
                    + "Not paged.")
    @Errors(404)
    public List<PlatformDto> listPlatforms(@PathVariable Long organizationId) {
        log.info("list platforms of organization {}", organizationId);
        List<PlatformDto> result = platforms.listInOrganization(organizationId);
        log.debug("listed {} platforms of organization {}", result.size(), organizationId);
        return result;
    }

    @GetMapping(PLATFORMS + "/{id}")
    @Tag(name = "Platforms")
    @Operation(operationId = "getOrganizationPlatform", summary = "Get an organization platform",
            description = "Returns one shared platform of the organization and the products that use it.")
    @Errors(404)
    public PlatformDto getPlatform(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("get platform {} of organization {}", id, organizationId);
        PlatformDto result = platforms.getInOrganization(organizationId, id);
        log.debug("platform {} of organization {} is {}", id, organizationId, LogText.safe(result.name()));
        return result;
    }

    @PostMapping(PLATFORMS)
    @ResponseStatus(HttpStatus.CREATED)
    @Tag(name = "Platforms")
    @Operation(operationId = "createOrganizationPlatform", summary = "Create an organization platform",
            description = "Adds a platform (a cloud cluster, a SaaS service, an on-premise installation) that every "
                    + "product of the organization can use. The name must be unique within the organization, "
                    + "private platforms included. `environmentIds` are organization environments. No product uses "
                    + "it yet: add it to a product with `PUT /api/v1/products/{productId}/scope/platforms/{id}`.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = {
                            @ExampleObject(name = "Azure AKS cluster", value = ApiExamples.PLATFORM_CLOUD),
                            @ExampleObject(name = "On-premise Linux", value = ApiExamples.PLATFORM_ON_PREM)})))
    @Errors({400, 404, 409})
    public PlatformDto createPlatform(@PathVariable Long organizationId,
                                      @Valid @RequestBody PlatformRequest request) {
        log.info("create platform {} for organization {}", LogText.safe(request.name()), organizationId);
        PlatformDto created = platforms.createInOrganization(organizationId, request);
        log.info("platform {} (id {}) created for organization {}",
                LogText.safe(created.name()), created.id(), organizationId);
        return created;
    }

    @PutMapping(PLATFORMS + "/{id}")
    @Tag(name = "Platforms")
    @Operation(operationId = "updateOrganizationPlatform", summary = "Update an organization platform",
            description = "Changes the platform for every product that uses it. Send the complete object.")
    @Errors({400, 404, 409})
    public PlatformDto updatePlatform(@PathVariable Long organizationId, @PathVariable Long id,
                                      @Valid @RequestBody PlatformRequest request) {
        log.info("update platform {} of organization {}", id, organizationId);
        PlatformDto updated = platforms.updateInOrganization(organizationId, id, request);
        log.info("platform {} (id {}) updated for organization {}",
                LogText.safe(updated.name()), updated.id(), organizationId);
        return updated;
    }

    @DeleteMapping(PLATFORMS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Tag(name = "Platforms")
    @Operation(operationId = "deleteOrganizationPlatform", summary = "Delete an organization platform",
            description = "Deletes the platform. Refused with 409 while any product uses it or a system runs on "
                    + "it; `details` names them.")
    @Errors({404, 409})
    public void deletePlatform(@PathVariable Long organizationId, @PathVariable Long id) {
        log.info("delete platform {} of organization {}", id, organizationId);
        platforms.deleteInOrganization(organizationId, id);
        log.info("platform {} deleted from organization {}", id, organizationId);
    }
}
