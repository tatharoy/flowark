package com.flowark.model.workflow;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

public record TagsRequest(
        @NotNull Set<@NotBlank @Size(max = 50) String> tags) {
}
