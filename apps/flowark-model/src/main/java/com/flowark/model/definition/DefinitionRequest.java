package com.flowark.model.definition;

import com.flowark.model.enums.ConfigurationMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A platform, system or workflow definition to validate or apply: one object or a list of "
        + "objects, in the shape of the matching part of the product definition schema.")
public record DefinitionRequest(
        @Schema(description = "The JSON text: one object or an array of objects.",
                example = "[{\"name\":\"Azure AKS\",\"deploymentModel\":\"cloud\",\"provider\":\"azure\"}]")
        @NotBlank @Size(max = 2000000) String content,
        @Schema(description = "merge (default) creates and updates the listed items and keeps the rest; sync also "
                + "deletes what the document does not list, and needs prune=true to apply.")
        ConfigurationMode mode,
        @Schema(description = "When true nothing is written; the response says what Apply would do.",
                example = "false")
        Boolean dryRun,
        @Schema(description = "Confirms that sync may delete the items the document does not list.",
                example = "false")
        Boolean prune,
        @Schema(description = "Systems: create the systems a workflow names that do not exist yet "
                + "(type application, marked for review) on platformId.",
                example = "true")
        Boolean createMissingSystems,
        @Schema(description = "Platform for the created systems. Used only with createMissingSystems.",
                example = "1")
        Long platformId) {
}
