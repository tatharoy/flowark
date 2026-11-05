package com.flowark.model.investigation;

import com.flowark.model.enums.SystemType;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One system of a health table (mode C).")
public record HealthRow(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Kind of system.")
        SystemType systemType,
        @Schema(description = "Environment name.",
                example = "production")
        String environment,
        @Schema(description = "Covering tool, if any.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Registered dashboard for this system in this environment; a workflow-tagged one "
                + "is preferred. Absent when none exists.",
                example = "https://grafana.example.com/d/pay-latency")
        String dashboardUrl,
        @Schema(description = "The covering tool's base URL for this environment.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "False means no dashboard is registered, so the UI should flag the gap.",
                example = "true")
        boolean hasDashboard) {
}
