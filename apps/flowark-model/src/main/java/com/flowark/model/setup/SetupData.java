package com.flowark.model.setup;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SetupData(
        @Size(max = 255) String productName,
        @Size(max = 50) String defaultMode,
        @Valid List<ToolSelection> tools,
        @Valid List<LogSchemaEntry> logSchema) {
}
