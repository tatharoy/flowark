package com.flowark.model.attributes;

import com.flowark.model.enums.AttributeRole;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One field detected in a sample, with the suggested meaning and where to save it.")
public record DetectedField(
        @Schema(description = "Field name as written in the sample.",
                example = "correlationId")
        String name,
        @Schema(description = "Value in the sample.",
                example = "abc-123")
        String value,
        @Schema(description = "Suggested meaning.")
        AttributeRole role,
        @Schema(description = "auto, confirm or ignored.",
                example = "auto")
        String confidence,
        @Schema(description = "Why the field is suggested, or why it needs confirmation.",
                example = "looks like an identifier")
        String reason,
        @Schema(description = "Value to store; {identifier} for identifier fields.",
                example = "{identifier}")
        String valueToSave,
        @Schema(description = "Suggested object kind to save on: product, environment, platform, system, workflow "
                + "or tool.",
                example = "product")
        String targetType,
        @Schema(description = "Suggested object id.",
                example = "1")
        Long targetId,
        @Schema(description = "Suggested object name.",
                example = "Flowark Demo")
        String targetName,
        @Schema(description = "any, type or tool.",
                example = "any")
        String binding,
        @Schema(description = "Suggested environment scope.")
        Long environmentId) {
}
