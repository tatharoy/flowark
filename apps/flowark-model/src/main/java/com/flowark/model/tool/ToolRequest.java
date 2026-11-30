package com.flowark.model.tool;

import com.flowark.model.enums.LinkKind;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.validation.ValidHttpUrl;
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
        @Schema(description = "Display name; unique within the organization, case-insensitive.",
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
        @Schema(description = "Attribute entries for every product that uses the tool.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Free-form informational key/value pairs. Never used in queries.")
        Map<String, Object> metadata,
        @Schema(description = "Base URL of the tool per environment; overrides baseUrl. An environment with "
                + "neither an entry here nor a default baseUrl gets no links.")
        @Valid List<ToolEnvironmentDto> environments,
        @Schema(description = "Optional default base URL, used by every environment that has no entry in "
                + "environments. A new environment inherits it.",
                example = "https://splunk.example.com")
        @Size(max = 1000) @ValidHttpUrl String baseUrl,
        @Schema(description = "Which links this tool entry produces: log_search, service, trace, problems. Empty "
                + "means the category default (logging: log_search, apm: service and problems, tracing: "
                + "trace, metrics and other: none). Only kinds the vendor offers are accepted.",
                example = "[\"service\", \"trace\"]")
        @Size(max = 4) List<LinkKind> links) {

    public ToolRequest(String name, ToolCategory category, String vendor, String icon, String searchUrlTemplate,
                       Map<String, String> variables, List<AttributeEntry> attributes,
                       Map<String, Object> metadata, List<ToolEnvironmentDto> environments, String baseUrl) {
        this(name, category, vendor, icon, searchUrlTemplate, variables, attributes, metadata, environments,
                baseUrl, null);
    }
}
