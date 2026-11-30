package com.flowark.model.tool;

import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "The base URL of a tool in one environment. It is also used as the Login link, so "
        + "users can authenticate before opening a deep link.")
public record ToolEnvironmentDto(
        @Schema(description = "Environment this URL applies to; must belong to the organization.",
                example = "3")
        @NotNull Long environmentId,
        @Schema(description = "Absolute http(s) URL of the tool in that environment, without a trailing path.",
                example = "https://splunk.example.com")
        @NotBlank @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}
