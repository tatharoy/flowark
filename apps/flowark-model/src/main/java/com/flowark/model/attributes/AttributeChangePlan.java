package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What a change set does, or did when applied. Nothing is applied when there are "
        + "errors or when dryRun is true.")
public record AttributeChangePlan(
        @Schema(description = "True when every change can be applied.",
                example = "true")
        boolean valid,
        @Schema(description = "True when the changes were written.",
                example = "false")
        boolean applied,
        @Schema(description = "The changes with their outcome.")
        List<AttributeChangeItem> items,
        @Schema(description = "Problems, with JSON pointers.")
        List<AttributeChangeError> errors) {
}
