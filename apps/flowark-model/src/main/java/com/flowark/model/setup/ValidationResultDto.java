package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Result of a URL check.")
public record ValidationResultDto(
        @Schema(description = "True when the URL is well-formed. Connectivity is never tested.",
                example = "true")
        boolean valid,
        @Schema(description = "Explanation.",
                example = "The URL format is valid. Connectivity is not tested because Flowark never calls "
                + "your tools.")
        String message) {
}
