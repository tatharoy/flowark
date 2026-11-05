package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Saved progress of the setup wizard.")
public record SetupStateDto(
        @Schema(description = "Last step saved (1 to 5).",
                example = "3")
        int currentStep,
        @Schema(description = "True once the wizard has been finished.",
                example = "false")
        boolean completed,
        @Schema(description = "Data collected so far.")
        SetupData data) {
}
