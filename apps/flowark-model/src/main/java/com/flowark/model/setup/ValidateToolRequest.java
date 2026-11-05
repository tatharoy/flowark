package com.flowark.model.setup;

import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A tool URL to check.")
public record ValidateToolRequest(
        @Schema(description = "Absolute http(s) URL.",
                example = "https://splunk.example.com")
        @NotBlank @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}
