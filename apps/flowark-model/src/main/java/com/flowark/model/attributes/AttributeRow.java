package com.flowark.model.attributes;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One attribute value as stored on one object, shown in the Attributes and Tools list "
        + "with its status for the chosen system and environment.")
public record AttributeRow(
        @Schema(description = "tool, environment, platform, product, system or workflow.",
                example = "platform")
        String layer,
        @Schema(description = "Kind of the object that holds the value; product_environment and product_tool are "
                + "the product's own entries on an organization environment or tool.",
                example = "platform")
        String ownerType,
        @Schema(description = "Id of that object.",
                example = "1")
        Long ownerId,
        @Schema(description = "Name of that object.",
                example = "Azure Greenfield AKS cluster")
        String ownerName,
        @Schema(description = "any (every tool), type (every tool of a category) or tool (one tool entry).",
                example = "type")
        String binding,
        @Schema(description = "Tool id when bound to one tool.")
        Long toolId,
        @Schema(description = "Tool category when bound by type.")
        ToolCategory type,
        @Schema(description = "Field name.",
                example = "kubernetes.cluster")
        String name,
        @Schema(description = "Field value.",
                example = "aks-prod-cluster")
        String value,
        @Schema(description = "What the field means.")
        AttributeRole role,
        @Schema(description = "Environment the value is scoped to, if any.")
        Long environmentId,
        @Schema(description = "Region the value is scoped to, if any.",
                example = "eastus")
        String region,
        @Schema(description = "used, overridden, other_environment or from_metadata.",
                example = "used")
        String status) {
}
