package com.flowark.model.context;

import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "How a link would be built for one system, environment and tool, without running "
        + "an investigation.")
public record ContextPreview(
        @Schema(description = "System id.",
                example = "1")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Tool id.",
                example = "1")
        Long toolId,
        @Schema(description = "Tool name.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Tool category.")
        ToolCategory category,
        @Schema(description = "Environment id.",
                example = "2")
        Long environmentId,
        @Schema(description = "Environment name.",
                example = "prod")
        String environmentName,
        @Schema(description = "Region used (the requested one or the platform's default location).",
                example = "eastus")
        String region,
        @Schema(description = "The merged fields with their source layers.")
        List<ContextField> fields,
        @Schema(description = "The filter text the tool's search will contain.",
                example = "kubernetes.cluster=\"aks-prod-cluster\"")
        String filters,
        @Schema(description = "Problems such as conflicting values or a missing default region.",
                example = "[]")
        List<String> warnings) {
}
