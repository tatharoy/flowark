package com.flowark.model.tool;

import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Create or update a monitoring tool (Splunk, Datadog, Kibana and so on) that "
        + "investigation deep links point to.")
public record ToolRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Splunk")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "What the tool is mainly used for.")
        @NotNull ToolCategory category,
        @Schema(description = "Selects the adapter that builds the search URL. Use custom together with "
                + "searchUrlTemplate.")
        @NotNull ToolVendor vendor,
        @Schema(description = "Optional icon identifier for the UI.",
                example = "splunk")
        @Size(max = 100) String icon,
        @Schema(description = "Log field that holds the identifier, used when a system does not set its own.",
                example = "correlationId")
        @Size(max = 255) String defaultIdentifierField,
        @Schema(description = "Log index or source searched, used when a system does not set its own.",
                example = "main")
        @Size(max = 255) String defaultLogIndex,
        @Schema(description = "Optional. Overrides the vendor's search URL. Must start with {{base_url}} or "
                + "http(s). Tokens: {{base_url}}, {{index}}, {{identifier_field}}, "
                + "{{correlation_id}}, {{time_from}}, {{time_to}}, {{time_from_epoch}}, "
                + "{{time_to_epoch}}, {{environment}}, {{system_name}} plus your own variables.",
                example = "{{base_url}}/search?field={{identifier_field}}&value={{correlation_id}}")
        @Size(max = 2000) String searchUrlTemplate,
        @Schema(description = "Optional extra template tokens, for example the Grafana datasource or the AWS "
                + "region.",
                example = "{\"datasource\": \"loki\"}")
        Map<String, String> variables,
        @Schema(description = "Base URL of the tool per environment. A tool can only produce links for "
                + "environments listed here.")
        @Valid List<ToolEnvironmentDto> environments) {
}
