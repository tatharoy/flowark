package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Which environment to check a system's attributes in, and how far back to look.")
public record AttributeCheckRequest(
        @Schema(description = "Environment whose values and tool addresses are used.", example = "3")
        @NotNull Long environmentId,
        @Schema(description = "Region, for a multi-region environment; the platform default when left out.",
                example = "eu-west-1", nullable = true)
        @Size(max = 100) String region,
        @Schema(description = "How many minutes back the search looks: 5 to 10080 (7 days). 1440 (one day) when left "
                + "out. A system with little traffic needs a longer window.", example = "1440", nullable = true)
        @Min(5) @Max(10080) Integer windowMinutes) {
}
