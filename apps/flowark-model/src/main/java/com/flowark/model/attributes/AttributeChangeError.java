package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Why a change cannot be applied.")
public record AttributeChangeError(
        @Schema(description = "JSON pointer of the failing change.",
                example = "/changes/0")
        String path,
        @Schema(description = "What is wrong.",
                example = "Unknown system 99")
        String message) {
}
