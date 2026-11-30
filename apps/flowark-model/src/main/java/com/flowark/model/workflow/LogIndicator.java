package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A log field that signals success or failure.")
public record LogIndicator(
        @Schema(description = "Log field name.",
                example = "status")
        String field,
        @Schema(description = "Expected value; * means any non-null value.",
                example = "*")
        String value) {
}
