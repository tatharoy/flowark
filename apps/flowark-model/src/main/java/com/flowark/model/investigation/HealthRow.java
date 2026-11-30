package com.flowark.model.investigation;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One system of a health table (mode C).")
public record HealthRow(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Coarse system category.",
                example = "application")
        String systemType,
        @Schema(description = "Environment name.",
                example = "production")
        String environment,
        @Schema(description = "Platform the system runs on.",
                example = "Azure Greenfield AKS cluster")
        String platformName,
        @Schema(description = "Covering tool, if any.",
                example = "Splunk")
        String toolName,
        @Schema(description = "First matching static dashboard for this system in this environment; absent when "
                + "none exists.",
                example = "https://dynatrace.example.com/d/aks")
        String dashboardUrl,
        @Schema(description = "The covering tool's base URL for this environment.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "False means no dashboard is registered, so the UI should flag the gap.",
                example = "true")
        boolean hasDashboard) {
}
