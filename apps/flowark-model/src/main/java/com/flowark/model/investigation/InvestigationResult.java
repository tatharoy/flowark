package com.flowark.model.investigation;

import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.enums.InvestigationResultMode;
import java.time.Instant;
import java.util.List;

public record InvestigationResult(
        InvestigationResultMode mode,
        String identifier,
        Long environmentId,
        String environmentName,
        Long workflowId,
        Instant timeFrom,
        Instant timeTo,
        List<SystemLink> links,
        AggregatedLink aggregatedLink,
        List<HealthRow> healthRows,
        List<DashboardLinkDto> dashboardLinks,
        List<MissingLink> missingLinks) {
}
