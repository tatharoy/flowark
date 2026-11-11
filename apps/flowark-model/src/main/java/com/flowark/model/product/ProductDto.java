package com.flowark.model.product;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.InvestigationMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Schema(description = "A product as returned by the API.")
public record ProductDto(
        @Schema(description = "Product identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Payments Platform")
        String name,
        @Schema(description = "Free-text description.",
                example = "Card payments and refunds")
        String description,
        @Schema(description = "Environment pre-selected in the UI, if any.",
                example = "3")
        Long defaultEnvironmentId,
        @Schema(description = "Default tool; the first tool created is chosen automatically.",
                example = "1")
        Long defaultToolId,
        @Schema(description = "Default investigation mode.")
        InvestigationMode investigationModeDefault,
        @Schema(description = "True once the setup wizard has been completed.",
                example = "true")
        boolean setupCompleted,
        @Schema(description = "Product-level attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Product-level static dashboards.")
        List<Dashboard> dashboards,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt,
        @Schema(description = "Last update time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant updatedAt,
        @Schema(description = "Organization the product belongs to; its environments and tools come from there.",
                example = "1")
        Long organizationId,
        @Schema(description = "Ids of the organization environments this product uses, in creation order.",
                example = "[1, 2, 3]")
        List<Long> environmentIds,
        @Schema(description = "Ids of the organization tools this product uses.",
                example = "[1, 4]")
        List<Long> toolIds) {

    public ProductDto(Long id, String name, String description, Long defaultEnvironmentId, Long defaultToolId,
                      InvestigationMode investigationModeDefault, boolean setupCompleted, List<AttributeEntry> attributes,
                      List<Dashboard> dashboards, Map<String, Object> metadata, Instant createdAt, Instant updatedAt) {
        this(id, name, description, defaultEnvironmentId, defaultToolId, investigationModeDefault, setupCompleted,
                attributes, dashboards, metadata, createdAt, updatedAt, null, List.of(), List.of());
    }
}
