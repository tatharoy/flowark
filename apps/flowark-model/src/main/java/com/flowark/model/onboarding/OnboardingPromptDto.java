package com.flowark.model.onboarding;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One onboarding prompt: instructions for an AI assistant (GitHub Copilot or Claude) that reads a "
        + "company's repositories and produces JSON to upload into Flowark. Run them in order.")
public record OnboardingPromptDto(
        @Schema(description = "Stable name used in the download addresses.", example = "systems-discovery")
        String name,
        @Schema(description = "Display name.", example = "Flowark systems discovery")
        String title,
        @Schema(description = "What the prompt produces.",
                example = "Discover a product's systems and their platforms from its repositories.")
        String description,
        @Schema(description = "Position in the order to run the prompts: 1 first.", example = "1")
        int order,
        @Schema(description = "Name of the prompt that must be run, and its output uploaded, before this one. Null "
                + "for the first.", example = "systems-discovery", nullable = true)
        String runAfter,
        @Schema(description = "File name of the Copilot prompt.", example = "systems-discovery.prompt.md")
        String copilotFileName,
        @Schema(description = "File name of the Claude skill archive.", example = "flowark-systems-discovery.zip")
        String skillFileName,
        @Schema(description = "Size of the Copilot prompt in bytes.", example = "105833")
        long copilotBytes) {
}
