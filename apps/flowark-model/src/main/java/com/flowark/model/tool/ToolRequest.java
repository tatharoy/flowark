package com.flowark.model.tool;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Create or update a monitoring tool (Splunk, Datadog, Dynatrace and so on) that "
        + "investigation deep links point to.")
public record ToolRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Splunk")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "What the tool is mainly used for; attribute entries of the same type are used "
                + "with it.")
        @NotNull ToolCategory category,
        @Schema(description = "Lowercase vendor key. splunk, datadog, elk, dynatrace, grafana and cloudwatch "
                + "have built-in search links; any other vendor needs a searchUrlTemplate.",
                example = "splunk")
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9_-]{0,49}") String vendor,
        @Schema(description = "Optional icon identifier for the UI.",
                example = "splunk")
        @Size(max = 100) String icon,
        @Schema(description = "Optional. Overrides the vendor's search URL; must start with {{base_url}} or "
                + "http(s). Tokens: {{base_url}}, {{index}}, {{identifier_field}}, "
                + "{{correlation_id}}, {{filters}}, {{time_from}}, {{time_to}}, "
                + "{{time_from_epoch}}, {{time_to_epoch}}, {{environment}}, {{system_name}}, "
                + "{{region}} and your own variables.",
                example = "{{base_url}}/search?{{filters}}q={{correlation_id}}")
        @Size(max = 2000) String searchUrlTemplate,
        @Schema(description = "Optional extra template tokens, for example the Grafana datasource.",
                example = "{\"datasource\": \"loki\"}")
        Map<String, String> variables,
        @Schema(description = "Reserved for tool-wide attribute entries.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Free-form informational key/value pairs. Never used in queries.")
        Map<String, Object> metadata,
        @Schema(description = "Base URL of the tool per environment. A tool only produces links for "
                + "environments listed here.")
        @Valid List<ToolEnvironmentDto> environments) {
}
