package com.flowark.model.environment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record EnvironmentRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 255) String label,
        @PositiveOrZero Integer sortOrder) {
}
