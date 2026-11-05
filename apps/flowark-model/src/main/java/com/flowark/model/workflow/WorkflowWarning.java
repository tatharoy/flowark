package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A non-blocking problem found in a workflow.")
public record WorkflowWarning(
        @Schema(description = "Machine-readable code, for example MISSING_CORRELATION_MAPPING.",
                example = "MISSING_CORRELATION_MAPPING")
        String code,
        @Schema(description = "Explanation.",
                example = "Connection Payment API -> Payments DB has no correlation mapping")
        String message,
        @Schema(description = "Calling system of the connection concerned.",
                example = "2")
        Long fromSystemId,
        @Schema(description = "Called system of the connection concerned.",
                example = "4")
        Long toSystemId) {
}
