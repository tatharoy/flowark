package com.flowark.model.organization;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

@Schema(description = "Create or update an organization: the company or unit that runs Flowark for many products. "
        + "Environments and tools are defined once in the organization and each product chooses the ones it uses.")
public record OrganizationRequest(
        @Schema(description = "Display name; unique across organizations, case-insensitive. HTML tags are removed.",
                example = "Acme Corp")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional free-text description.",
                example = "All digital products of Acme")
        @Size(max = 2000) String description,
        @Schema(description = "Free-form informational key/value pairs (owner, contact). Never used in queries.")
        Map<String, Object> metadata) {
}
