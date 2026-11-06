package com.flowark.model.platform;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A place a platform runs: a cloud region or a data centre.")
public record Location(
        @Schema(description = "Location name; attribute fields use it as their region.",
                example = "eastus")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Optional human-readable label.",
                example = "East US")
        @Size(max = 255) String label,
        @Schema(description = "True for the default location (at most one per platform). It is used when an "
                + "investigation passes no region. Sent as \"default\" in JSON.",
                example = "true")
        @JsonProperty("default") boolean defaultLocation) {
}
