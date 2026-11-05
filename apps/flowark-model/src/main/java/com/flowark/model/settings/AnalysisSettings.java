package com.flowark.model.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Tier 2: connector and masking configuration (used by later releases).")
public record AnalysisSettings(
        @Schema(description = "Mask personal data before anything is sent to an AI model.",
                example = "true")
        boolean piiMaskingEnabled,
        @Schema(description = "Regular expressions for personal data. Each must compile; at most 50.",
                example = "[\"\\\\b\\\\d{13,16}\\\\b\"]")
        List<@NotBlank @Size(max = 500) String> piiPatterns,
        @Schema(description = "Free-form connector settings. Keys ending in url must hold an http(s) URL.",
                example = "{\"splunkUrl\": \"https://splunk.example.com\", \"requestTimeoutSeconds\": \"30\"}")
        Map<String, String> connectorConfig) {
}
