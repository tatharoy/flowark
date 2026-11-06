package com.flowark.model.environment;

import com.flowark.model.context.AttributeEntry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

@Schema(description = "An environment as returned by the API.")
public record EnvironmentDto(
        @Schema(description = "Environment identifier.",
                example = "2")
        Long id,
        @Schema(description = "Short unique name.",
                example = "production")
        String name,
        @Schema(description = "Human-readable label.",
                example = "Production (EU)")
        String label,
        @Schema(description = "True when the environment runs in several regions.",
                example = "true")
        boolean multiRegion,
        @Schema(description = "Attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata) {
}
