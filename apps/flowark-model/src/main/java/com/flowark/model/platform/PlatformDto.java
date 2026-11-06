package com.flowark.model.platform;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.PlatformType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Schema(description = "A platform as returned by the API.")
public record PlatformDto(
        @Schema(description = "Platform identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Azure Greenfield AKS cluster")
        String name,
        @Schema(description = "Description.",
                example = "Shared AKS cluster for payments")
        String description,
        @Schema(description = "How it is deployed.")
        DeploymentModel deploymentModel,
        @Schema(description = "Cloud provider.")
        CloudProvider provider,
        @Schema(description = "Regions or data centres.")
        List<Location> locations,
        @Schema(description = "Runtime technology.")
        PlatformType type,
        @Schema(description = "Environments the platform exists in; empty means all.",
                example = "[1, 2]")
        Set<Long> environmentIds,
        @Schema(description = "Typed attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Static dashboards.")
        List<Dashboard> dashboards,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt) {
}
