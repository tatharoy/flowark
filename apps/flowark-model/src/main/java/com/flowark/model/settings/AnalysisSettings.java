package com.flowark.model.settings;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public record AnalysisSettings(
        boolean piiMaskingEnabled,
        List<@NotBlank @Size(max = 500) String> piiPatterns,
        Map<String, String> connectorConfig) {
}
