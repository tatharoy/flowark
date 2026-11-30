package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What a successful or failed call looks like in the logs.")
public record LogOutcome(
        @Schema(description = "HTTP status codes for this outcome (synchronous calls).",
                example = "[200, 201]")
        List<Integer> statusCodes,
        @Schema(description = "Status codes after which the caller retries.",
                example = "[500, 503]")
        List<Integer> retryableCodes,
        @Schema(description = "For asynchronous calls: true when the broker retries.",
                example = "true")
        Boolean retryable,
        @Schema(description = "Log fields that confirm this outcome.")
        List<LogIndicator> indicators) {
}
