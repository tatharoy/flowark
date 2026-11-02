package com.flowark.model.topology;

import jakarta.validation.constraints.Positive;

public record Viewport(
        double x,
        double y,
        @Positive double zoom) {
}
