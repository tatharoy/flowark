package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Optional request/response contract for one connection: what to search for in the "
        + "logs once you reach the tool.")
public record LogHints(
        @Schema(description = "Request-side hints.")
        LogHintsRequest request,
        @Schema(description = "Response-side hints.")
        LogHintsResponse response) {
}
