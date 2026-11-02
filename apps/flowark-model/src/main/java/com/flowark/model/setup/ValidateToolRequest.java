package com.flowark.model.setup;

import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ValidateToolRequest(
        @NotBlank @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}
