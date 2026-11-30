package com.flowark.model.context;

import com.flowark.model.enums.AttributeRole;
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
        boolean usedInQuery,
        @Schema(description = "What the field means (correlation id, service, index...), when the attribute names a role.")
        AttributeRole role,
        @Schema(description = "Name of the object that holds the winning value, for example the platform or system name.",
                example = "Azure Greenfield AKS cluster")
        String owner) {

    public ContextField(String fieldName, String value, ToolCategory type, String source, String region,
                        boolean usedInQuery) {
        this(fieldName, value, type, source, region, usedInQuery, null, null);
    }
}
