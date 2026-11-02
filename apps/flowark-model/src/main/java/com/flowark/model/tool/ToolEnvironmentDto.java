package com.flowark.model.tool;

import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ToolEnvironmentDto(
        @NotNull Long environmentId,
        @NotBlank @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}
