package com.flowark.model.investigation;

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
        @Schema(description = "Region used for a multi-region environment: the requested one or the default "
                + "location.",
                example = "eastus")
        String regionUsed,
        @Schema(description = "Start of the time range used (UTC).",
                example = "2026-11-05T09:00:00Z")
        Instant timeFrom,
        @Schema(description = "End of the time range used (UTC).",
                example = "2026-11-05T10:00:00Z")
        Instant timeTo,
        @Schema(description = "Mode A: one deep link per system and tool.")
        List<SystemLink> links,
        @Schema(description = "Mode B: the single aggregated search link.")
        AggregatedLink aggregatedLink,
        @Schema(description = "Mode C: one row per system.")
        List<HealthRow> healthRows,
        @Schema(description = "Static dashboards of the platforms, systems and workflow that match the "
                + "investigation.")
        List<DashboardHit> dashboards,
        @Schema(description = "Mode A: systems or tools that could not be linked, with reasons.")
        List<MissingLink> missingLinks,
        @Schema(description = "One row per system in flow order, with whether it is deployed in the environment. "
                + "Filled for workflow and system requests.")
        List<SystemRow> systems,
        @Schema(description = "Links that cover the whole workflow: one log search over all its systems, the "
                + "whole-transaction trace and a problems page.")
        List<WorkflowLink> workflowLinks) {

    public InvestigationResult(InvestigationResultMode mode, String identifier, Long environmentId,
                               String environmentName, Long workflowId, String regionUsed, Instant timeFrom,
                               Instant timeTo, List<SystemLink> links, AggregatedLink aggregatedLink,
                               List<HealthRow> healthRows, List<DashboardHit> dashboards,
                               List<MissingLink> missingLinks) {
        this(mode, identifier, environmentId, environmentName, workflowId, regionUsed, timeFrom, timeTo, links,
                aggregatedLink, healthRows, dashboards, missingLinks, List.of(), List.of());
    }
}
