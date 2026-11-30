package com.flowark.model.investigation;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A static dashboard that matches the investigation.")
public record DashboardHit(
        @Schema(description = "Dashboard name.",
                example = "AKS Cluster Overview")
        String name,
        @Schema(description = "Dashboard URL.",
                example = "https://dynatrace.example.com/d/aks")
        String url,
        @Schema(description = "Tool serving the dashboard, if any.",
                example = "Dynatrace")
        String toolName,
        @Schema(description = "Where the dashboard is registered: system, platform, workflow or product.",
                example = "platform")
        String ownerType,
        @Schema(description = "Name of that system, platform, workflow or product.",
                example = "Azure Greenfield AKS cluster")
        String ownerName,
        @Schema(description = "Environment name it applies to, if restricted.",
                example = "production")
        String environment,
        @Schema(description = "Region it applies to, if restricted.",
                example = "eastus")
        String region) {
}
