package com.flowark.model.prompt;

import com.flowark.model.enums.BlankChoice;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/** A pasted query to be checked and turned into a prompt. Nothing is saved. */
@Schema(description = "A query to check and turn into a prompt. It is run once; nothing is saved.")
public record PromptConvertRequest(
        @Schema(description = "The tool the query is for; only dynatrace.", example = "dynatrace")
        @NotBlank @Size(max = 40) String tool,
        @Schema(description = "The query as pasted; it must start with fetch or timeseries.",
                example = "fetch logs | filter service.name == \"product-api\"") @NotBlank @Size(max = 8000)
        String query,
        @Schema(description = "True to have the words written again for the same query.", example = "false",
                nullable = true) Boolean again,
        @Schema(description = "What each value of the query should become, by the value. Values left out get "
                + "Flowark's own choice.", nullable = true) @Size(max = 20) Map<String, BlankChoice> choices,
        @Schema(description = "Environment to run it in; the product's default environment when absent.",
                example = "4", nullable = true) Long environmentId) {
}
