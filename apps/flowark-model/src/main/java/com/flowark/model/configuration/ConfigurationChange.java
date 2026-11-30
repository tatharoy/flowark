package com.flowark.model.configuration;

import com.flowark.model.enums.ChangeAction;
import com.flowark.model.enums.DefinitionKind;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One item of the plan: what applying the document does to it.")
public record ConfigurationChange(
        @Schema(description = "The kind of item.")
        DefinitionKind kind,
        @Schema(description = "The item's name.",
                example = "Payment API")
        String name,
        @Schema(description = "create, update, unchanged or delete.")
        ChangeAction action,
        @Schema(description = "JSON pointer of the item in the document; absent for deletions.",
                example = "/systems/0")
        String pointer) {
}
