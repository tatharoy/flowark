package com.flowark.model.topology;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

@Schema(description = "Saved position of one system on the canvas.")
public record NodeLayout(
        @Schema(description = "System shown by the node; must be one of the workflow's systems.",
                example = "2")
        @NotNull Long systemId,
        @Schema(description = "Horizontal position in pixels, not negative.",
                example = "340")
        @PositiveOrZero double x,
        @Schema(description = "Vertical position in pixels, not negative.",
                example = "160")
        @PositiveOrZero double y) {
}
