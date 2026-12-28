package com.flowark.model.prompt;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A new prompt, or the new content of one. */
@Schema(description = "A new prompt, or the new content of one. Blanks are {workflow}, {system}, {system2}, "
        + "{system3}, {id} and {correlationId}; a prompt has {id} or {correlationId}, not both.")
public record PromptRequest(
        @Schema(description = "Name shown in the library, unique in the product whatever the capitals.",
                example = "Most common errors") @NotBlank @Size(max = 80) String name,
        @Schema(description = "The question in plain words, with its blanks in braces.",
                example = "What are the most common errors of {system}?") @NotBlank @Size(max = 2000) String text,
        @Schema(description = "Whether the prompt is a favorite. When absent: false for a new prompt, unchanged "
                + "otherwise.", example = "true", nullable = true) Boolean favorite,
        @Schema(description = "Version of the prompt that was read; required to change one, ignored for a new one.",
                example = "0", nullable = true) Long version,
        @Schema(description = "Optional query behind the prompt. It must start with fetch or timeseries, and its "
                + "blanks, in quotes, must be the same as the text's.",
                example = "fetch logs | filter service.name == \"{system}\"", nullable = true)
        @Size(max = 8000) String query,
        @Schema(description = "The tool the query is for; only dynatrace.", example = "dynatrace", nullable = true)
        @Size(max = 40) String queryTool) {
}
