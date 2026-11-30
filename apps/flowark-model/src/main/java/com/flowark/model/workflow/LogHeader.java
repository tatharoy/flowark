package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A header sent on a call.")
public record LogHeader(
        @Schema(description = "Header name.",
                example = "X-Correlation-ID")
        String name,
        @Schema(description = "Log field the header value is stored in.",
                example = "correlationId")
        String logFieldAlias) {
}
