package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Set;

@Schema(description = "A workflow in list results.")
public record WorkflowSummaryDto(
        @Schema(description = "Workflow identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Create Payment")
        String name,
        @Schema(description = "Free-text description.",
                example = "Customer payment from gateway to settlement")
        String description,
        @Schema(description = "Where the flow starts.")
        EntryPoint entryPoint,
        @Schema(description = "Name of the entry system.",
                example = "API Gateway")
        String entrySystemName,
        @Schema(description = "True when marked as a favorite.",
                example = "true")
        boolean favorite,
        @Schema(description = "Labels.",
                example = "[\"critical\", \"payments\"]")
        Set<String> tags,
        @Schema(description = "Number of systems.",
                example = "7")
        int systemCount,
        @Schema(description = "Number of connections.",
                example = "6")
        int connectionCount,
        @Schema(description = "Last update time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant updatedAt) {
}
