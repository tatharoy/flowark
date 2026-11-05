package com.flowark.model.environment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

@Schema(description = "Create or update an environment (for example dev, staging, production) within a "
        + "product.")
public record EnvironmentRequest(
        @Schema(description = "Short unique name within the product, case-insensitive.",
                example = "production")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Optional human-readable label.",
                example = "Production (EU)")
        @Size(max = 255) String label,
        @Schema(description = "Optional display order, lowest first. Defaults to 0.",
                example = "3")
        @PositiveOrZero Integer sortOrder) {
}
