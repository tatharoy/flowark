package com.flowark.model.attributes;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One change: set (add or replace) or remove a field on an object.")
public record AttributeChange(
        @Schema(description = "set or remove.",
                example = "set")
        String action,
        @Schema(description = "product, environment, platform, system, workflow, tool, or product_environment and "
                + "product_tool for the product's own entries on an organization environment or tool (ownerId is "
                + "then the environment or tool id).",
                example = "system")
        String ownerType,
        @Schema(description = "Id of the object.",
                example = "2")
        Long ownerId,
        @Schema(description = "any, type or tool.",
                example = "any")
        String binding,
        @Schema(description = "Tool id when binding is tool.")
        Long toolId,
        @Schema(description = "Tool category when binding is type.")
        ToolCategory type,
        @Schema(description = "Field name.",
                example = "index")
        String name,
        @Schema(description = "Field value (set only).",
                example = "payments")
        String value,
        @Schema(description = "What the field means.")
        AttributeRole role,
        @Schema(description = "Environment scope.")
        Long environmentId,
        @Schema(description = "Region scope.",
                example = "eastus")
        String region) {
}
