package com.flowark.model.topology;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record NodeLayout(
        @NotNull Long systemId,
        @PositiveOrZero double x,
        @PositiveOrZero double y) {
}
