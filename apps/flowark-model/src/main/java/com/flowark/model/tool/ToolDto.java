package com.flowark.model.tool;

import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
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
        @Schema(description = "Vendor adapter used to build search URLs.")
        ToolVendor vendor,
        @Schema(description = "Icon identifier for the UI.",
                example = "splunk")
        String icon,
        @Schema(description = "Default log field holding the identifier.",
                example = "correlationId")
        String defaultIdentifierField,
        @Schema(description = "Default log index or source.",
                example = "main")
        String defaultLogIndex,
        @Schema(description = "Custom search URL template, if any.",
                example = "{{base_url}}/search?q={{correlation_id}}")
        String searchUrlTemplate,
        @Schema(description = "Extra template tokens.",
                example = "{\"datasource\": \"loki\"}")
        Map<String, String> variables,
        @Schema(description = "Base URL per environment.")
        List<ToolEnvironmentDto> environments) {
}
