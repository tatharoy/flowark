package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A change with its outcome in the plan.")
public record AttributeChangeItem(
        @Schema(description = "The requested change.")
        AttributeChange change,
        @Schema(description = "create, update, unchanged or delete.",
                example = "create")
        String outcome,
        @Schema(description = "Name of the object.",
                example = "Payment API")
        String ownerName) {
}
