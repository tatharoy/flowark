package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Everything that reaches one system for the chosen environment: the stored entries by "
        + "layer, the merged result and the final query per tool.")
public record SystemAttributeView(
        @Schema(description = "System id; absent for the product-wide view.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Environment id.",
                example = "2")
        Long environmentId,
        @Schema(description = "Region used for a multi-region environment.",
                example = "eastus")
        String region,
        @Schema(description = "Owner of each layer.")
        List<LayerOwner> layers,
        @Schema(description = "Every stored value that reaches the system.")
        List<AttributeRow> rows,
        @Schema(description = "The merged fields.")
        List<EffectiveRow> effective,
        @Schema(description = "The final query per tool entry and link kind.")
        List<ToolQuery> queries,
        @Schema(description = "Tools of the product with no address in this environment.")
        List<String> hiddenTools,
        @Schema(description = "Problems such as conflicting values.")
        List<String> warnings) {
}
