package com.flowark.model.organization;

import com.flowark.model.context.AttributeEntry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One environment or tool of the organization, and whether this product uses it.")
public record ScopeItemDto(
        @Schema(description = "Id of the environment or tool.",
                example = "3")
        Long id,
        @Schema(description = "Name of the environment or tool.",
                example = "Splunk")
        String name,
        @Schema(description = "True when the product uses it.",
                example = "true")
        boolean used,
        @Schema(description = "The product's own attribute entries for it. They are applied right after the "
                + "organization's entries and win over them by field name. Empty when the product adds none.")
        List<AttributeEntry> attributes,
        @Schema(description = "Number of products of the organization that use it.",
                example = "4")
        int productCount,
        @Schema(description = "True for a platform that is private to this product; it cannot be stopped, only "
                + "deleted. Always false for environments and tools.",
                example = "false")
        boolean privateToProduct) {
}
