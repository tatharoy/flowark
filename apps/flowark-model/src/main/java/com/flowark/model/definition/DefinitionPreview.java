package com.flowark.model.definition;

import com.flowark.model.enums.ConfigurationMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The result of validating, dry-running or applying a definition. Validation never writes.")
public record DefinitionPreview(
        @Schema(description = "True when there are no errors.",
                example = "true")
        boolean valid,
        @Schema(description = "Everything wrong with the document, each naming the item and the field. Nothing is "
                + "changed while there are errors.",
                example = "[\"[0].platform: unknown platform 'Nowhere'\"]")
        List<String> errors,
        @Schema(description = "One entry per item: create, update, unchanged or (sync) delete.")
        List<DefinitionItem> items,
        @Schema(description = "Systems named by a workflow that do not exist yet.",
                example = "[\"refund-svc\"]")
        List<String> missingSystems,
        @Schema(description = "merge or sync.")
        ConfigurationMode mode,
        @Schema(description = "True when nothing was written because it was a dry run.",
                example = "false")
        boolean dryRun,
        @Schema(description = "True when the changes were written.",
                example = "false")
        boolean applied) {
}
