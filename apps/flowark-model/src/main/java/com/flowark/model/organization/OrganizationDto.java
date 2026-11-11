package com.flowark.model.organization;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;

@Schema(description = "An organization as returned by the API. It owns the environments and tools that its "
        + "products share.")
public record OrganizationDto(
        @Schema(description = "Organization identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Acme Corp")
        String name,
        @Schema(description = "Free-text description.",
                example = "All digital products of Acme")
        String description,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Number of products in the organization.",
                example = "12")
        int productCount,
        @Schema(description = "Number of environments the organization defines.",
                example = "3")
        int environmentCount,
        @Schema(description = "Number of tools the organization defines.",
                example = "6")
        int toolCount,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-10T10:15:30Z")
        Instant createdAt,
        @Schema(description = "Last update time (UTC).",
                example = "2026-11-10T10:15:30Z")
        Instant updatedAt) {
}
