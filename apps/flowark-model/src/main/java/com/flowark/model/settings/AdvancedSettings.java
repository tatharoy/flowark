package com.flowark.model.settings;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdvancedSettings(
        @NotBlank @Pattern(regexp = "none|anthropic|openai|azure_openai|bedrock") String aiProvider,
        @Size(max = 100) String aiModel,
        @Size(max = 500) String aiApiKey,
        boolean aiApiKeySet,
        @Min(1) @Max(3650) Integer dataRetentionDays,
        @Pattern(regexp = "bezier|straight|step") String canvasEdgeStyle,
        @Pattern(regexp = "sm|md|lg") String canvasArrowSize,
        @Pattern(regexp = "horizontal|vertical") String canvasLayout) {
}
