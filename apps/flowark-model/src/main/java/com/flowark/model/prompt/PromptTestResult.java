package com.flowark.model.prompt;

import io.swagger.v3.oas.annotations.media.Schema;

/** How a test of a query went: counts only. */
@Schema(description = "A query that ran: how many rows it returned and how long it took. The rows are not returned.")
public record PromptTestResult(
        @Schema(description = "Rows the query returned.", example = "3") int rows,
        @Schema(description = "Time it took, in milliseconds.", example = "800") long durationMs) {
}
