package com.flowark.model.system;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import com.flowark.model.environment.EnvironmentDto;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record SystemDto(
        Long id,
        String name,
        String description,
        SystemType type,
        String framework,
        String platform,
        String team,
        Long toolId,
        String toolName,
        String logIndex,
        String identifierField,
        String repositoryUrl,
        String icon,
        Map<String, Object> metadata,
        Boundary boundary,
        ExternalInfo externalInfo,
        List<EnvironmentDto> environments,
        Instant createdAt) {
}
