package com.flowark.model.investigation;

import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.enums.InvestigationResultMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

@Schema(description = "Result of an investigation. Which fields are filled depends on the mode.")
public record InvestigationResult(
        @Schema(description = "A, B or C.")
        InvestigationResultMode mode,
        @Schema(description = "The identifier searched for; absent in mode C.",
                example = "ord-2026-7f3a")
        String identifier,
        @Schema(description = "Environment id.",
                example = "3")
        Long environmentId,
        @Schema(description = "Environment name.",
                example = "production")
        String environmentName,
        @Schema(description = "Workflow id when one was used.",
                example = "1")
        Long workflowId,
        @Schema(description = "Start of the time range used (UTC).",
                example = "2026-11-05T09:00:00Z")
        Instant timeFrom,
        @Schema(description = "End of the time range used (UTC).",
                example = "2026-11-05T10:00:00Z")
        Instant timeTo,
        @Schema(description = "Mode A: one deep link per system with a tool.")
        List<SystemLink> links,
        @Schema(description = "Mode B: the single aggregated search link.")
        AggregatedLink aggregatedLink,
        @Schema(description = "Mode C: one row per system.")
        List<HealthRow> healthRows,
        @Schema(description = "Dashboards tagged to the selected workflow in this environment.")
        List<DashboardLinkDto> dashboardLinks,
        @Schema(description = "Mode A: systems that could not be linked, with reasons.")
        List<MissingLink> missingLinks) {
}
