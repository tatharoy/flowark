package com.flowark.model.prompt;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/** A query with blanks and a value for each, to be run once. */
@Schema(description = "A query with test values. Flowark fills in the blanks and runs it once over the last hour.")
public record PromptTestRequest(
        @Schema(description = "The tool the query is for; only dynatrace.", example = "dynatrace")
        @NotBlank @Size(max = 40) String tool,
        @Schema(description = "The query with its blanks in quotes.",
                example = "fetch logs | filter service.name == \"{system}\"") @NotBlank @Size(max = 8000)
        String query,
        @Schema(description = "The value of each blank, by the blank's name: a system name, or an id as typed.",
                nullable = true) @Size(max = 10) Map<String, @Size(max = 500) String> values,
        @Schema(description = "Environment to run it in; the product's default environment when absent.",
                example = "4", nullable = true) Long environmentId) {
}
