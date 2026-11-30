package com.flowark.model.topology;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

@Schema(description = "Canvas pan and zoom.")
public record Viewport(
        @Schema(description = "Horizontal pan.",
                example = "0")
        double x,
        @Schema(description = "Vertical pan.",
                example = "0")
        double y,
        @Schema(description = "Zoom factor, greater than zero.",
                example = "1.0")
        @Positive double zoom) {
}
