package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One question of the attributes assistant, about what one log line cannot tell.")
public record AssistQuestion(
        @Schema(description = "The question.", example = "What is the cluster name in staging and prod?")
        String text,
        @Schema(description = "Short answers to pick from, the assistant's guess first.",
                example = "[\"stg_aks and prod_aks\", \"Same cluster everywhere\"]")
        List<String> options,
        @Schema(description = "Whether the user may type an answer of their own.", example = "true")
        Boolean allowText) {
}
