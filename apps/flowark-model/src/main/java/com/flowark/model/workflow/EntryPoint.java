package com.flowark.model.workflow;

import com.flowark.model.enums.HttpMethod;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record EntryPoint(
        @NotNull Long systemId,
        @NotNull HttpMethod method,
        @NotBlank @Size(max = 1000) String endpoint) {
}
