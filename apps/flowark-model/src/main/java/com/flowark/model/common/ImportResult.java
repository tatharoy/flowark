package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Outcome of an import.")
public record ImportResult(
        @Schema(description = "New items created.",
                example = "7")
        int imported,
        @Schema(description = "Existing items overwritten (duplicatePolicy=update).",
                example = "0")
        int updated,
        @Schema(description = "Rows ignored because they already exist (duplicatePolicy=skip) or repeat inside "
                + "the file.",
                example = "2")
        int skipped,
        @Schema(description = "Rows that were invalid and not imported.")
        List<ImportRowError> errors) {
}
