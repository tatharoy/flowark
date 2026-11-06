package com.flowark.model.product;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.InvestigationMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Create or update a product. A product is the top-level container that owns "
        + "environments, tools, platforms, systems, workflows and settings.")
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
        @Schema(description = "Optional. Tool used for the aggregated search link (mode B) and for systems that "
                + "name no tool; must belong to this product. Only used on update.",
                example = "1")
        Long defaultToolId,
        @Schema(description = "Default investigation mode; links_only when left out.")
        InvestigationMode investigationModeDefault,
        @Schema(description = "Product-level attribute entries: values that apply to all of this product's "
                + "systems.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Product-level static dashboards.")
        @Size(max = 200) @Valid List<Dashboard> dashboards,
        @Schema(description = "Free-form informational key/value pairs.")
        Map<String, Object> metadata) {
}
