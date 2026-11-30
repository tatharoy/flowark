package com.flowark.model.definition;

import com.flowark.model.enums.ChangeAction;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What a definition does to one item, matched by name.")
public record DefinitionItem(
        @Schema(description = "Item name.",
                example = "Payment API")
        String name,
        @Schema(description = "create, update, unchanged or delete.")
        ChangeAction action,
        @Schema(description = "What changes for an update; empty otherwise.",
                example = "[\"description\"]")
        List<String> changes) {
}
