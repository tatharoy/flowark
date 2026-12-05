package com.flowark.model.settings;

import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Saves the connector of one tool. */
@Schema(description = "Sets how Flowark reads one tool. The credential is only ever a reference into the secret store; a "
        + "token or key pasted here is refused. Flowark makes read calls only, so use a read-only credential.")
public record ConnectorRequest(
        @Schema(description = "cli (the vendor's official CLI, bundled in the agent image) or mcp (an MCP server).",
                example = "cli") @NotNull Transport transport,
        @Schema(description = "Read operations Flowark may run through this tool; at least one.")
        @NotEmpty @Size(max = 6) List<@NotNull Operation> capabilities,
        @Schema(description = "Searches at a time against this tool.", example = "3") @Min(1) Integer maxConcurrent,
        @Schema(description = "Optional cap of reads per minute.", example = "60") @Min(1) Integer rateLimitPerMinute,
        @Schema(description = "Pinned CLI version (cli transport).", example = "0.40.0") @Size(max = 50) String cliVersion,
        @Schema(description = "Address of the MCP server; required for the mcp transport.",
                example = "https://mcp.example.com") @Size(max = 2000) @ValidHttpUrl String mcpUrl,
        @Schema(description = "Reference into the secret store: env:NAME, file:/path, vault:..., aws-sm:..., azure-kv:..., "
                + "gcp-sm:... or cyberark:.... Never the credential itself.", example = "env:FLOWARK_DT_READ_TOKEN")
        @NotBlank @Size(max = 1000) String secretRef) {
}
