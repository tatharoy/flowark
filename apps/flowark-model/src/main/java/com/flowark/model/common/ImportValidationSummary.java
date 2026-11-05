package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Dry-run result of an import file. Nothing is saved until you call the matching "
        + "import endpoint.")
public record ImportValidationSummary(
        @Schema(description = "Rows read from the file.",
                example = "10")
        int totalRows,
        @Schema(description = "Rows that would be created (valid and not duplicates).",
                example = "7")
        int validRows,
        @Schema(description = "Rows that already exist in the inventory or repeat inside the file.",
                example = "2")
        int duplicateRows,
        @Schema(description = "Rows that are invalid, each with the reason.")
        List<ImportRowError> errors,
        @Schema(description = "Names of the duplicate rows.",
                example = "[\"Payment API\"]")
        List<String> duplicates) {
}
