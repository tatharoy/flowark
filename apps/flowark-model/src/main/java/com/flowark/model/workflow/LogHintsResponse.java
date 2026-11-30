package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Hints about what success and failure look like in the logs.")
public record LogHintsResponse(
        @Schema(description = "How a successful call appears.")
        LogOutcome success,
        @Schema(description = "How a failed call appears.")
        LogOutcome failure) {
}
