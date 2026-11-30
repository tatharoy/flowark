package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Save wizard progress. Steps 1 to the given step are validated; you can go back "
        + "by saving a lower step.")
public record SetupStepRequest(
        @Schema(description = "Step being saved, 1 to 5.",
                example = "3")
        @Min(1) @Max(6) int step,
        @Schema(description = "The complete wizard data so far.")
        @NotNull @Valid SetupData data) {
}
