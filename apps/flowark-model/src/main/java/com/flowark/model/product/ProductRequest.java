package com.flowark.model.product;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Create or update a product. A product is the top-level container that owns "
        + "environments, tools, systems, workflows, dashboard links and settings.")
public record ProductRequest(
        @Schema(description = "Display name; unique across products, case-insensitive. HTML tags are removed.",
                example = "Payments Platform")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional free-text description.",
                example = "Card payments and refunds")
        @Size(max = 2000) String description,
        @Schema(description = "Optional. Environment pre-selected in the UI; must belong to this product. Only "
                + "used on update.",
                example = "3")
        Long defaultEnvironmentId,
        @Schema(description = "Optional. Tool used for the aggregated search link (investigation Mode B); must "
                + "belong to this product. Only used on update.",
                example = "1")
        Long primaryToolId) {
}
