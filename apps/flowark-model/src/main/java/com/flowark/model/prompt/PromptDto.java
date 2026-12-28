package com.flowark.model.prompt;

import io.swagger.v3.oas.annotations.media.Schema;

/** A prompt of a product's Prompt library: one of the defaults that ship with Flowark, or one somebody saved. */
@Schema(description = "A prompt of the product's Prompt library. Everyone who opens the product sees the same ones.")
public record PromptDto(
        @Schema(description = "Key of the prompt, unique in the product: the default's own key, or a generated one.",
                example = "full-health-check") String key,
        @Schema(description = "Name shown in the library.", example = "Full health check") String name,
        @Schema(description = "The question in plain words, with its blanks in braces.",
                example = "Check every system in {workflow}: response times, error logs and open problems.")
        String text,
        @Schema(description = "True when the prompt is a favorite of the product.", example = "true") boolean favorite,
        @Schema(description = "True for a default that ships with Flowark; it cannot be deleted.", example = "true")
        boolean builtIn,
        @Schema(description = "True when the name or text of a default was changed, so it can be reset.",
                example = "false") boolean changed,
        @Schema(description = "Version to send back when changing the prompt; 0 for a default nobody has changed.",
                example = "0") long version,
        @Schema(description = "The query behind the prompt, with its blanks in quotes; absent for an ordinary prompt.",
                example = "fetch logs | filter service.name == \"{system}\"", nullable = true) String query,
        @Schema(description = "The tool the query is for; absent for an ordinary prompt.", example = "dynatrace",
                nullable = true) String queryTool,
        @Schema(description = "The query before its last change, so it can be restored.",
                example = "fetch logs", nullable = true) String previousQuery) {
}
