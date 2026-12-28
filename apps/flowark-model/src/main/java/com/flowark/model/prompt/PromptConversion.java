package com.flowark.model.prompt;

import com.flowark.model.enums.BlankChoice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** What a pasted query became: its steps, a name, a text and the query with blanks. */
@Schema(description = "What a pasted query does, and the prompt made of it. No rows or log lines.")
public record PromptConversion(
        @Schema(description = "Suggested name.", example = "Most common errors") String name,
        @Schema(description = "Suggested words, with blanks.", example = "What are the errors of {system}?")
        String text,
        @Schema(description = "The query as it was pasted.",
                example = "fetch logs | filter service.name == \"product-api\"") String source,
        @Schema(description = "The query with blanks in place of the values.",
                example = "fetch logs | filter service.name == \"{system}\"") String query,
        @Schema(description = "What the query does, step by step.") List<String> steps,
        @Schema(description = "Things to know about the query.") List<String> notes,
        @Schema(description = "The values found in the query, with what each becomes.") List<Value> values) {

    @Schema(description = "One value of the query and what it becomes when the prompt is asked.")
    public record Value(
            @Schema(description = "The value in the query.", example = "product-api") String value,
            @Schema(description = "The field it is compared with.", example = "service.name") String field,
            @Schema(description = "What it becomes.") BlankChoice choice,
            @Schema(description = "What it can become.") List<BlankChoice> options) {
    }
}
