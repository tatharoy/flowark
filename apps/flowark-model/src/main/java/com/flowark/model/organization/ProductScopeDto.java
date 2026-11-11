package com.flowark.model.organization;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Which of the organization's environments and tools a product uses, with the product's own "
        + "attribute overrides.")
public record ProductScopeDto(
        @Schema(description = "Product identifier.",
                example = "1")
        Long productId,
        @Schema(description = "Organization the product belongs to.",
                example = "1")
        Long organizationId,
        @Schema(description = "Every environment of the organization, in creation order.")
        List<ScopeItemDto> environments,
        @Schema(description = "Every tool of the organization, by name.")
        List<ScopeItemDto> tools,
        @Schema(description = "Every platform the product can use: the organization's shared platforms and the "
                + "product's own private ones.")
        List<ScopeItemDto> platforms) {
}
