package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A row of an uploaded file that could not be imported.")
public record ImportRowError(
        @Schema(description = "1-based row number in the file, not counting the header.",
                example = "3")
        int row,
        @Schema(description = "Why the row was rejected.",
                example = "Unknown environment 'moon'")
        String message) {
}
