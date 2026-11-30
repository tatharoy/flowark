package com.flowark.model.configuration;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One problem found in a product definition document.")
public record ConfigurationIssue(
        @Schema(description = "JSON pointer to the offending part of the document.",
                example = "/systems/2/platform")
        String pointer,
        @Schema(description = "What is wrong.",
                example = "Unknown platform 'Azure AKS'")
        String message,
        @Schema(description = "A likely fix, for example the closest known name.",
                example = "Did you mean 'Azure AKS cluster'?")
        String suggestion) {
}
