package com.flowark.model.workflow;

import com.flowark.model.enums.Boundary;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A system taking part in a workflow.")
public record WorkflowSystemRef(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String name,
        @Schema(description = "Coarse system category.",
                example = "application")
        String type,
        @Schema(description = "internal or external (from the system's metadata; internal by default).")
        Boundary boundary,
        @Schema(description = "Position in the workflow's system list.",
                example = "1")
        int sortOrder) {
}
