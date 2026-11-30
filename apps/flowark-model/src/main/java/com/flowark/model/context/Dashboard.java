package com.flowark.model.context;

import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A static, pre-built dashboard (created by the SRE or application team). Dynamic "
        + "dashboards are generated from attributes instead.")
public record Dashboard(
        @Schema(description = "Display name.",
                example = "AKS Cluster Overview")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Absolute http(s) URL; other schemes such as javascript: are rejected.",
                example = "https://dynatrace.example.com/d/aks")
        @NotBlank @Size(max = 2000) @ValidHttpUrl String url,
        @Schema(description = "Optional description.",
                example = "Node and pod health")
        @Size(max = 2000) String description,
        @Schema(description = "Tool that serves the dashboard.",
                example = "3")
        Long toolId,
        @Schema(description = "Tool name (alternative to toolId).",
                example = "Dynatrace")
        @Size(max = 255) String tool,
        @Schema(description = "Environment the dashboard shows. Leave out for all environments.",
                example = "2")
        Long environmentId,
        @Schema(description = "Environment name (alternative to environmentId).",
                example = "prod")
        @Size(max = 255) String environment,
        @Schema(description = "Region the dashboard shows (multi-region environments).",
                example = "eastus")
        @Size(max = 100) String region,
        @Schema(description = "On a system or platform dashboard: workflow name that tags it, so it also "
                + "appears when that workflow is investigated.",
                example = "Create Payment")
        @Size(max = 255) String workflow) {
}
