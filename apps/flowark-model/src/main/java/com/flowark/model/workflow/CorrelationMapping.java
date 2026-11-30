package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "How the identifier is renamed between two systems, for example orderId upstream "
        + "becomes paymentRef downstream. A connection without one produces a warning but "
        + "can still be saved.")
public record CorrelationMapping(
        @Schema(description = "Identifier field in the calling (upstream) system.",
                example = "orderId")
        @NotBlank @Size(max = 255) String upstreamField,
        @Schema(description = "Identifier field in the called (downstream) system.",
                example = "paymentRef")
        @NotBlank @Size(max = 255) String downstreamField) {
}
