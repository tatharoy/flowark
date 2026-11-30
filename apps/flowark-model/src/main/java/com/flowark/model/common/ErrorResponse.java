package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

@Schema(description = "Uniform error body returned for every 4xx and 5xx response. It never contains "
        + "stack traces or internal details.")
public record ErrorResponse(
        @Schema(description = "When the error happened (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant timestamp,
        @Schema(description = "HTTP status code.",
                example = "400")
        int status,
        @Schema(description = "HTTP reason phrase.",
                example = "Bad Request")
        String error,
        @Schema(description = "Short summary of what went wrong.",
                example = "Validation failed")
        String message,
        @Schema(description = "Per-field problems, or names of the items that caused a conflict. Empty when "
                + "there is nothing more to say.")
        List<FieldErrorDetail> details) {
}
