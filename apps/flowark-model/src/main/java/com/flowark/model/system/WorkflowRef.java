package com.flowark.model.system;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A workflow a system takes part in.")
public record WorkflowRef(
        @Schema(description = "Workflow id.",
                example = "3")
        Long id,
        @Schema(description = "Workflow name.",
                example = "Payment Processing")
        String name) {
}
