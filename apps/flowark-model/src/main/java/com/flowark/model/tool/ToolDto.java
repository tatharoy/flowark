package com.flowark.model.tool;

import com.flowark.model.enums.LinkKind;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

@Schema(description = "A tool as returned by the API.")
public record ToolDto(
        @Schema(description = "Tool identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Splunk")
        String name,
        @Schema(description = "What the tool is mainly used for.")
        ToolCategory category,
        @Schema(description = "Lowercase vendor key.",
                example = "splunk")
        String vendor,
        @Schema(description = "Icon identifier for the UI.",
                example = "splunk")
        String icon,
        @Schema(description = "Custom search URL template, if any.",
                example = "{{base_url}}/search?q={{correlation_id}}")
        String searchUrlTemplate,
        @Schema(description = "Extra template tokens.",
                example = "{\"datasource\": \"loki\"}")
        Map<String, String> variables,
        @Schema(description = "Attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Base URL per environment (overrides the default).")
        List<ToolEnvironmentDto> environments,
        @Schema(description = "Default base URL, used by every environment without its own entry.",
                example = "https://splunk.example.com")
        String baseUrl,
        @Schema(description = "Which links the tool entry produces (log_search, service, trace, problems). Empty "
                + "means the category default.")
        List<LinkKind> links,
        @Schema(description = "Organization that defines the tool; every product of it can use it.",
                example = "1")
        Long organizationId,
        @Schema(description = "Ids of the products that use the tool.",
                example = "[1, 2]")
        List<Long> productIds) {

    public ToolDto(Long id, String name, ToolCategory category, String vendor, String icon, String searchUrlTemplate,
                   Map<String, String> variables, List<AttributeEntry> attributes, Map<String, Object> metadata,
                   List<ToolEnvironmentDto> environments, String baseUrl, List<LinkKind> links) {
        this(id, name, category, vendor, icon, searchUrlTemplate, variables, attributes, metadata, environments,
                baseUrl, links, null, List.of());
    }
}
