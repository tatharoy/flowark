package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A change the assistant proposes, with the names to show it by. Save the changes with "
        + "POST /attributes/changes after the user has reviewed them.")
public record AssistedChange(
        @Schema(description = "The change, ready to send.")
        AttributeChange change,
        @Schema(description = "Name of the object it is saved on.", example = "AKS payments")
        String ownerName,
        @Schema(description = "Name of the environment it applies to, when it differs per environment.", example = "prod",
                nullable = true)
        String environmentName) {
}
