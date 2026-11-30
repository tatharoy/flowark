package com.flowark.model.organization;

import com.flowark.model.context.AttributeEntry;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Start using an organization environment or tool in a product, optionally with the product's "
        + "own attribute entries for it.")
public record ScopeItemRequest(
        @Schema(description = "Optional. The product's own attribute entries for this environment or tool. They win "
                + "over the organization's entries by field name and apply to this product only. Leave out or send an "
                + "empty list for none.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes) {
}
