package com.flowark.model.investigation;

import com.flowark.model.enums.SystemType;

public record HealthRow(
        Long systemId,
        String systemName,
        SystemType systemType,
        String environment,
        String toolName,
        String dashboardUrl,
        String loginUrl,
        boolean hasDashboard) {
}
