package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

@Schema(description = "Replace a workflow's tags.")
public record TagsRequest(
        @Schema(description = "The complete new set of tags. HTML tags are removed and duplicates ignored.",
                example = "[\"critical\", \"payments\"]")
        @NotNull Set<@NotBlank @Size(max = 50) String> tags) {
}
