package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Changes to apply together to any objects of the product.")
public record AttributeChangeSet(
        @Schema(description = "The changes.")
        List<AttributeChange> changes) {
}
