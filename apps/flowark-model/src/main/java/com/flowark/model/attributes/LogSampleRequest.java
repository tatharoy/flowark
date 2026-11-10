package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A pasted tool sample to learn attribute fields from. Every filter is optional.")
public record LogSampleRequest(
        @Schema(description = "The pasted text: an app log line, JSON, an access log, a Kubernetes prefix or a "
                + "search query. At most 64 KB.",
                example = "level=INFO service=payment-api correlationId=abc-123")
        String sample,
        @Schema(description = "System the sample belongs to.")
        Long systemId,
        @Schema(description = "Workflow the sample belongs to.")
        Long workflowId,
        @Schema(description = "Tool the sample was taken from.")
        Long toolId,
        @Schema(description = "Environment the sample was taken from.")
        Long environmentId,
        @Schema(description = "Region the sample was taken from.",
                example = "eastus")
        String region) {
}
