package com.flowark.model.environment;

import com.flowark.model.context.AttributeEntry;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Create or update an environment (for example dev, staging, production). "
        + "Environments belong to the organization and are shared by the products that use them.")
public record EnvironmentRequest(
        @Schema(description = "Short name, unique within the organization, case-insensitive.",
                example = "production")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Optional human-readable label.",
                example = "Production (EU)")
        @Size(max = 255) String label,
        @Schema(description = "True when the environment runs in several regions; attribute fields and "
                + "dashboards may then carry a region.",
                example = "true")
        boolean multiRegion,
        @Schema(description = "Attribute entries for every product that uses the environment.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Free-form informational key/value pairs (owner, contact). Never used in queries.")
        Map<String, Object> metadata) {
}
