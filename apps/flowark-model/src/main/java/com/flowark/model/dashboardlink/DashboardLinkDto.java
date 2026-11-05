package com.flowark.model.dashboardlink;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A dashboard link as returned by the API.")
public record DashboardLinkDto(
        @Schema(description = "Link identifier.",
                example = "9")
        Long id,
        @Schema(description = "System id.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Environment id.",
                example = "3")
        Long environmentId,
        @Schema(description = "Environment name.",
                example = "production")
        String environmentName,
        @Schema(description = "Tagged workflow id, if any.",
                example = "1")
        Long workflowId,
        @Schema(description = "Tagged workflow name.",
                example = "Create Payment")
        String workflowName,
        @Schema(description = "Tool id, if any.",
                example = "5")
        Long toolId,
        @Schema(description = "Tool name.",
                example = "Grafana")
        String toolName,
        @Schema(description = "Display name.",
                example = "Latency and errors")
        String name,
        @Schema(description = "Dashboard URL.",
                example = "https://grafana.example.com/d/pay-latency")
        String url,
        @Schema(description = "Description.",
                example = "p50, p95 and p99 plus error rate")
        String description,
        @Schema(description = "Display order.",
                example = "1")
        int sortOrder) {
}
