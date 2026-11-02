package com.flowark.model.workflow;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CorrelationMapping(
        @NotBlank @Size(max = 255) String upstreamField,
        @NotBlank @Size(max = 255) String downstreamField) {
}
