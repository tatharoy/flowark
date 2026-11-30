package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The fields detected in a sample. Nothing is stored and no tool is called.")
public record LogSampleResult(
        @Schema(description = "Detected format: keyvalue, json, access_log, kubernetes_prefix or query.",
                example = "keyvalue")
        String format,
        @Schema(description = "The fields.")
        List<DetectedField> fields,
        @Schema(description = "Problems such as an unreadable part of the sample.")
        List<String> warnings) {
}
