package com.flowark.model.dashboardlink;

import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

@Schema(description = "Create or update a dashboard link: a bookmark to an existing APM board, Grafana "
        + "board or status page for one system in one environment.")
public record DashboardLinkRequest(
        @Schema(description = "System the dashboard belongs to.",
                example = "2")
        @NotNull Long systemId,
        @Schema(description = "Environment the dashboard shows; the system must run in it.",
                example = "3")
        @NotNull Long environmentId,
        @Schema(description = "Optional. When set, the link also appears in investigation results for that "
                + "workflow.",
                example = "1")
        Long workflowId,
        @Schema(description = "Optional. Tool providing the dashboard; defaults to the system's tool.",
                example = "5")
        Long toolId,
        @Schema(description = "Display name.",
                example = "Latency and errors")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Absolute http(s) URL. Other schemes such as javascript: are rejected.",
                example = "https://grafana.example.com/d/pay-latency")
        @NotBlank @Size(max = 2000) @ValidHttpUrl String url,
        @Schema(description = "Optional description.",
                example = "p50, p95 and p99 plus error rate")
        @Size(max = 2000) String description,
        @Schema(description = "Optional display order, lowest first.",
                example = "1")
        @PositiveOrZero Integer sortOrder) {
}
