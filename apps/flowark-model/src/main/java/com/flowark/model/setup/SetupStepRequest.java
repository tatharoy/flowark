package com.flowark.model.setup;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record SetupStepRequest(
        @Min(1) @Max(5) int step,
        @NotNull @Valid SetupData data) {
}
