package com.flowark.model.attributes;

import com.flowark.model.enums.AttributeRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One final field after merging the layers, with the layer that won and the values it "
        + "replaced.")
public record EffectiveRow(
        @Schema(description = "Field name.",
                example = "index")
        String name,
        @Schema(description = "Winning value.",
                example = "payments")
        String value,
        @Schema(description = "What the field means.")
        AttributeRole role,
        @Schema(description = "Layer of the winning value.",
                example = "system")
        String layer,
        @Schema(description = "Name of the object that holds the winning value.",
                example = "Payment API")
        String owner,
        @Schema(description = "Lower layers whose value for this field was replaced.")
        List<String> overridden,
        @Schema(description = "Whether the field is part of the query.",
                example = "true")
        boolean usedInQuery) {
}
