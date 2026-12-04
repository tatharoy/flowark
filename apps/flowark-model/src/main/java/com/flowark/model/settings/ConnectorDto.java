package com.flowark.model.settings;

import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** How Flowark reads one tool (Settings → Connectors). One row per tool of the organization. */
@Schema(description = "How Flowark reads one tool of the organization: through the vendor's CLI or an MCP server, with which "
        + "read operations, and the reference to its read-only credential in the secret store (never the credential). A tool "
        + "that has no connector is listed with configured false and no capabilities, and keeps links only.")
public record ConnectorDto(
        @Schema(description = "Tool id.", example = "3") Long toolId,
        @Schema(description = "Tool name.", example = "Dynatrace Logs") String toolName,
        @Schema(description = "The tool's vendor; it picks the adapter in the agent service.", example = "dynatrace")
        String vendor,
        @Schema(description = "cli or mcp. Absent while the tool has no connector.") Transport transport,
        @Schema(description = "Read operations Flowark may run through this tool: search_logs, get_trace, list_problems, "
                + "service_health, get_dashboard, run_panel_query. Empty while not configured.")
        List<Operation> capabilities,
        @Schema(description = "Searches at a time against this tool; the agent default applies when absent.", example = "3")
        Integer maxConcurrent,
        @Schema(description = "Optional cap of reads per minute, so scheduled reads and investigations do not use up the "
                + "quota the teams share.", example = "60") Integer rateLimitPerMinute,
        @Schema(description = "Pinned version of the vendor CLI, for the cli transport.", example = "0.40.0")
        String cliVersion,
        @Schema(description = "Address of the MCP server, for the mcp transport.", example = "https://mcp.example.com")
        String mcpUrl,
        @Schema(description = "Reference into the secret store (env:NAME, file:/path, vault:..., aws-sm:..., azure-kv:..., "
                + "gcp-sm:..., cyberark:...). Never the credential itself.", example = "env:FLOWARK_DT_READ_TOKEN")
        String secretRef,
        @Schema(description = "True when a connector is saved for this tool.", example = "true") boolean configured) {
}
