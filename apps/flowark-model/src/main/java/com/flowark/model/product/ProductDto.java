package com.flowark.model.product;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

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
        @Schema(description = "Tool used for aggregated search links; the first tool created is chosen "
                + "automatically.",
                example = "1")
        Long primaryToolId,
        @Schema(description = "Default investigation mode. Only links_only exists in this release.",
                example = "links_only")
        String investigationModeDefault,
        @Schema(description = "True once the setup wizard has been completed.",
                example = "true")
        boolean setupCompleted,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt,
        @Schema(description = "Last update time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant updatedAt) {
}
