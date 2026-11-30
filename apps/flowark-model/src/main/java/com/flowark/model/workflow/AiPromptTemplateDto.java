package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A prompt to paste into your own AI tool, together with your code or architecture "
        + "documentation, to produce an import file.")
public record AiPromptTemplateDto(
        @Schema(description = "The prompt text. The AI is asked to return only a JSON array that the workflow "
                + "import accepts.",
                example = "You are documenting how API requests flow through a distributed system. ...")
        String prompt) {
}
