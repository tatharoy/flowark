package com.flowark.model.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Everything the wizard has collected. Send the complete object on every step. "
        + "Step 4 (log schema) has nothing to collect any more: the identifier field and "
        + "log index are set per system.")
public record SetupData(
        @Schema(description = "Step 1: product name.",
                example = "Payments Platform")
        @Size(max = 255) String productName,
        @Schema(description = "Step 3: the mode shown in the wizard, ai_assisted or links_only. Informational: the "
                + "product's mode is saved on the product (`PUT /products/{id}`), and finishing the wizard does not "
                + "change it.",
                example = "ai_assisted")
        @Size(max = 50) String defaultMode,
        @Schema(description = "Step 3: tools the team uses.")
        @Valid List<ToolSelection> tools) {
}
