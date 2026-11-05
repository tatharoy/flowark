package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Everything the wizard has collected. Send the complete object on every step.")
public record SetupData(
        @Schema(description = "Step 1: product name.",
                example = "Payments Platform")
        @Size(max = 255) String productName,
        @Schema(description = "Step 2: default investigation mode. Only links_only is available.",
                example = "links_only")
        @Size(max = 50) String defaultMode,
        @Schema(description = "Step 3: tools the team uses.")
        @Valid List<ToolSelection> tools,
        @Schema(description = "Step 4: identifier field per tool; every tool needs one.")
        @Valid List<LogSchemaEntry> logSchema) {
}
