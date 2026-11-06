package com.flowark.model.configuration;

import com.flowark.model.enums.ConfigurationMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What validating or applying a product definition does (or would do).")
public record ConfigurationPlan(
        @Schema(description = "True when the document has no errors.",
                example = "true")
        boolean valid,
        @Schema(description = "merge or sync.")
        ConfigurationMode mode,
        @Schema(description = "True when nothing was written.",
                example = "false")
        boolean dryRun,
        @Schema(description = "True when the changes were written.",
                example = "true")
        boolean applied,
        @Schema(description = "Every item with the action taken, in the order applied.")
        List<ConfigurationChange> changes,
        @Schema(description = "Problems that stop the document from being applied; empty when valid.")
        List<ConfigurationIssue> errors,
        @Schema(description = "Non-blocking remarks.",
                example = "[\"No default tool is set\"]")
        List<String> warnings) {
}
