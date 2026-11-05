package com.flowark.model.environment;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "An environment as returned by the API.")
public record EnvironmentDto(
        @Schema(description = "Environment identifier.",
                example = "3")
        Long id,
        @Schema(description = "Short unique name.",
                example = "production")
        String name,
        @Schema(description = "Human-readable label.",
                example = "Production (EU)")
        String label,
        @Schema(description = "Display order, lowest first.",
                example = "3")
        int sortOrder) {
}
