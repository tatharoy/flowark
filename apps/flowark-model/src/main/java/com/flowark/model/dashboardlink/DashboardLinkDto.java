package com.flowark.model.dashboardlink;


public record DashboardLinkDto(
        Long id,
        Long systemId,
        String systemName,
        Long environmentId,
        String environmentName,
        Long workflowId,
        String workflowName,
        Long toolId,
        String toolName,
        String name,
        String url,
        String description,
        int sortOrder) {
}
