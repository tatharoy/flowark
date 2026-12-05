package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ConnectorService;
import com.flowark.model.settings.ConnectorDto;
import com.flowark.model.settings.ConnectorRequest;
import com.flowark.model.settings.ConnectorTestResult;
import io.swagger.v3.oas.annotations.Operation;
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

/** Settings → Connectors of an organization (Flowark Admin): how each tool is read, with a read-only credential reference. */
@Slf4j
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/connectors")
@Tag(name = "Settings")
public class ConnectorController {

    private final ConnectorService service;

    public ConnectorController(ConnectorService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listConnectors", summary = "List the connectors of the organization's tools",
            description = "One row per tool of the organization, so the screen shows every tool: `configured` is false (with no "
                    + "capabilities) for a tool that is only read through links. A connector says how Flowark reads the tool: "
                    + "`cli` (the vendor's official CLI, bundled in the agent service image) or `mcp` (an MCP server), which "
                    + "read operations it may run, optional limits, and `secretRef`, a reference into the secret store. The "
                    + "secret itself is never stored or returned. Only products in AI Assisted mode use connectors.")
    @Errors(404)
    public List<ConnectorDto> list(@PathVariable Long organizationId) {
        log.info("list connectors of organization {}", organizationId);
        List<ConnectorDto> result = service.list(organizationId);
        log.debug("listed {} tool rows of organization {}", result.size(), organizationId);
        return result;
    }

    @PutMapping("/{toolId}")
    @Operation(operationId = "saveConnector", summary = "Set how Flowark reads a tool",
            description = "Creates or replaces the connector of one tool. Send `transport` (`cli` or `mcp`), `capabilities` (at "
                    + "least one of `search_logs`, `get_trace`, `list_problems`, `service_health`, `get_dashboard`, "
                    + "`run_panel_query`), optional `maxConcurrent`, `rateLimitPerMinute` and `cliVersion`, `mcpUrl` (required "
                    + "for `mcp`) and `secretRef`, which must be a reference (`env:NAME`, `file:/path`, `vault:...`, "
                    + "`aws-sm:...`, `azure-kv:...`, `gcp-sm:...`, `cyberark:...`). A pasted token or key is refused with 400. "
                    + "Flowark makes read calls only, so the credential behind the reference must be read-only.")
    @Errors({400, 404})
    public ConnectorDto save(@PathVariable Long organizationId, @PathVariable Long toolId,
                             @Valid @RequestBody ConnectorRequest request) {
        log.info("save connector of tool {} in organization {} (transport {}, {} operations)", toolId, organizationId,
                request.transport(), request.capabilities().size());
        ConnectorDto saved = service.save(organizationId, toolId, request);
        log.info("connector of tool {} in organization {} saved", toolId, organizationId);
        return saved;
    }

    @DeleteMapping("/{toolId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteConnector", summary = "Stop reading a tool",
            description = "Removes the connector of the tool; it goes back to links only. The tool itself stays. Nothing happens "
                    + "when the tool had no connector.")
    @Errors(404)
    public void delete(@PathVariable Long organizationId, @PathVariable Long toolId) {
        log.info("delete connector of tool {} in organization {}", toolId, organizationId);
        service.delete(organizationId, toolId);
    }

    @PostMapping("/{toolId}/test")
    @Operation(operationId = "testConnector", summary = "Test read through a connector",
            description = "Asks the agent service to run one small read through the saved connector, to check the credential and "
                    + "the address. The answer (`ok`, a one-sentence `message`, `durationMs`) is shown once and never stored. "
                    + "A failed read, or an agent service that is not set up, is a normal 200 answer with `ok` false.")
    @Errors(404)
    public ConnectorTestResult test(@PathVariable Long organizationId, @PathVariable Long toolId) {
        log.info("test connector of tool {} in organization {}", toolId, organizationId);
        ConnectorTestResult result = service.test(organizationId, toolId);
        log.info("test of the connector of tool {} in organization {}: ok {}", toolId, organizationId, result.ok());
        return result;
    }
}
