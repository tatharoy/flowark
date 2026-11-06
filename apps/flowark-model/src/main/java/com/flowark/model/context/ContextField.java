package com.flowark.model.context;

import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One resolved field of a link, with where it came from.")
public record ContextField(
        @Schema(description = "Field name as the tool knows it.",
                example = "kubernetes.cluster")
        String fieldName,
        @Schema(description = "Resolved value.",
                example = "aks-prod-cluster")
        String value,
        @Schema(description = "Tool type the field was taken for.")
        ToolCategory type,
        @Schema(description = "Layer that supplied the value: environment, platform, product, system, workflow "
                + "or request.",
                example = "platform")
        String source,
        @Schema(description = "Region the value is specific to, if any.",
                example = "eastus")
        String region,
        @Schema(description = "False when the field was excluded and therefore left out of the query.",
                example = "true")
        boolean usedInQuery) {
}
