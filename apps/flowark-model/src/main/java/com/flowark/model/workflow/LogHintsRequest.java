package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Hints about what the request side of a call looks like in the logs.")
public record LogHintsRequest(
        @Schema(description = "Asynchronous calls: queue or topic name.",
                example = "payments.completed")
        String topic,
        @Schema(description = "Asynchronous calls: consumer group.",
                example = "notification-group")
        String consumerGroup,
        @Schema(description = "Parameters passed.")
        List<LogParam> params,
        @Schema(description = "Headers sent.")
        List<LogHeader> headers) {
}
