package com.flowark.model.onboarding;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One onboarding prompt: instructions for an AI assistant (GitHub Copilot, Claude or Cursor) that "
        + "reads a company's repositories and produces JSON to load into Flowark. There is one, product-discovery, "
        + "which writes the whole product as one file.")
public record OnboardingPromptDto(
        @Schema(description = "Stable name used in the download addresses.", example = "product-discovery")
        String name,
        @Schema(description = "Display name.", example = "Flowark product discovery")
        String title,
        @Schema(description = "What the prompt produces.",
                example = "Discover a whole product from its repositories and produce one JSON file.")
        String description,
        @Schema(description = "Position in the order to run the prompts: 1 first.", example = "1")
        int order,
        @Schema(description = "Name of the prompt that must be run, and its output uploaded, before this one. Null "
                + "when it runs on its own.", example = "product-discovery", nullable = true)
        String runAfter,
        @Schema(description = "File name of the Copilot prompt.", example = "product-discovery.prompt.md")
        String copilotFileName,
        @Schema(description = "File name of the Claude skill archive.", example = "flowark-product-discovery.zip")
        String skillFileName,
        @Schema(description = "Size of the Copilot prompt in bytes.", example = "149679")
        long copilotBytes,
        @Schema(description = "File name of the Cursor rule (saved under `.cursor/rules/`). Null when the prompt has "
                + "no Cursor form.", example = "flowark-product-discovery.mdc", nullable = true)
        String cursorFileName,
        @Schema(description = "Size of the Cursor rule in bytes. Null when the prompt has no Cursor form.",
                example = "149686", nullable = true)
        Long cursorBytes) {
}
