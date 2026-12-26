package com.flowark.model.attributes;

import com.flowark.model.enums.AttributeCheckStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The check of one system in one log tool: the search Flowark built from the system's attributes, "
        + "and whether the tool found records with it. Only counts are returned, never a log record.")
public record AttributeCheckItem(
        @Schema(description = "Tool id.", example = "1")
        Long toolId,
        @Schema(description = "Tool name.", example = "Dynatrace")
        String toolName,
        @Schema(description = "Vendor of the tool.", example = "dynatrace", nullable = true)
        String vendor,
        @Schema(description = "found, none, failed or not_checked.")
        AttributeCheckStatus status,
        @Schema(description = "How many records the search matched, when the tool says. Only with found or none.",
                example = "42", nullable = true)
        Integer count,
        @Schema(description = "The search that was run, or would have been.",
                example = "fetch logs | filter k8s.deployment.name == \"payment-api\"", nullable = true)
        String query,
        @Schema(description = "What happened in a sentence: the tool's answer, or why the search was not run.",
                example = "Dynatrace: the search found 42 records")
        String message,
        @Schema(description = "How long the read took, in milliseconds. Absent when nothing was run.", example = "420",
                nullable = true)
        Long durationMs) {
}
