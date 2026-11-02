package com.flowark.model.setup;

import jakarta.validation.constraints.Size;

public record LogSchemaEntry(
        @Size(max = 100) String toolName,
        @Size(max = 255) String identifierField,
        @Size(max = 255) String logIndex) {
}
