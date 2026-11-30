package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What a call is expected to return.")
public record ResponseSpec(
        @Schema(description = "Status codes that mean success.",
                example = "[200, 201]")
        List<Integer> successCodes,
        @Schema(description = "Status codes that mean failure.",
                example = "[400, 500]")
        List<Integer> errorCodes,
        @Schema(description = "Fields returned.",
                example = "[\"paymentId\", \"status\"]")
        List<String> responseFields) {
}
