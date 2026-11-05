package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "How identifiers appear in one tool (wizard step 4).")
public record LogSchemaEntry(
        @Schema(description = "Name of a tool chosen in step 3.",
                example = "Splunk")
        @Size(max = 100) String toolName,
        @Schema(description = "Log field holding the identifier.",
                example = "correlationId")
        @Size(max = 255) String identifierField,
        @Schema(description = "Optional default log index or source.",
                example = "main")
        @Size(max = 255) String logIndex) {
}
