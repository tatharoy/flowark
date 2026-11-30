package com.flowark.model.settings;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Tier 3: AI and canvas options.")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdvancedSettings(
        @Schema(description = "none, anthropic, openai, azure_openai or bedrock.",
                example = "none")
        @NotBlank @Pattern(regexp = "none|anthropic|openai|azure_openai|bedrock") String aiProvider,
        @Schema(description = "Model identifier; ignored when the provider is none.",
                example = "claude-model")
        @Size(max = 100) String aiModel,
        @Schema(description = "Write-only: send it to set or replace the key (8+ characters, no spaces). It is "
                + "stored encrypted and never returned. Omit to keep the existing key.",
                example = "sk-example-key-1234")
        @Size(max = 500) String aiApiKey,
        @Schema(description = "Read-only: true when a key is stored.",
                example = "false")
        boolean aiApiKeySet,
        @Schema(description = "How long to keep investigation data, 1 to 3650 days.",
                example = "90")
        @Min(1) @Max(3650) Integer dataRetentionDays,
        @Schema(description = "Edge routing on the workflow canvas: bezier, straight or step.",
                example = "bezier")
        @Pattern(regexp = "bezier|straight|step") String canvasEdgeStyle,
        @Schema(description = "Arrow size: sm, md or lg.",
                example = "md")
        @Pattern(regexp = "sm|md|lg") String canvasArrowSize,
        @Schema(description = "Default canvas direction: horizontal or vertical.",
                example = "horizontal")
        @Pattern(regexp = "horizontal|vertical") String canvasLayout) {
}
