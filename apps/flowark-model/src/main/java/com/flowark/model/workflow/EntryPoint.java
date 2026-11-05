package com.flowark.model.workflow;

import com.flowark.model.enums.HttpMethod;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Where a workflow starts: the system that receives the request, plus the HTTP "
        + "method and path.")
public record EntryPoint(
        @Schema(description = "System that receives the request; must be one of the workflow's systems.",
                example = "2")
        @NotNull Long systemId,
        @Schema(description = "HTTP method.")
        @NotNull HttpMethod method,
        @Schema(description = "API path.",
                example = "/api/v1/payments")
        @NotBlank @Size(max = 1000) String endpoint) {
}
