package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "One question of the attributes assistant and the user's answer.")
public record AssistExchange(
        @Schema(description = "The question the assistant asked.", example = "What is the cluster name in staging and prod?")
        @NotBlank @Size(max = 2000) String question,
        @Schema(description = "The user's answer: a choice, or their own words.", example = "stg_aks and prod_aks")
        @NotBlank @Size(max = 2000) String answer) {
}
