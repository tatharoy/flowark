package com.flowark.model.system;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Schema(description = "A system as returned by the API.")
public record SystemDto(
        @Schema(description = "System identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Payment API")
        String name,
        @Schema(description = "Description.",
                example = "Creates and settles card payments")
        String description,
        @Schema(description = "Platform id.",
                example = "1")
        Long platformId,
        @Schema(description = "Platform name.",
                example = "Azure Greenfield AKS cluster")
        String platformName,
        @Schema(description = "Coarse lowercase category.",
                example = "application")
        String type,
        @Schema(description = "Typed attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Static dashboards.")
        List<Dashboard> dashboards,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Environments the system is available in (those of its platform; empty platform "
                + "list means all of the product's environments).",
                example = "[1, 2]")
        List<Long> environmentIds,
        @Schema(description = "Workflows the system is part of, by name. Read only.")
        List<WorkflowRef> workflows,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt,
        @Schema(description = "The environments the system itself is limited to; empty means the same as its platform.",
                example = "[1]")
        List<Long> ownEnvironmentIds,
        @Schema(description = "Tools that never apply to this system.",
                example = "[3]")
        List<Long> excludedToolIds) {
}
