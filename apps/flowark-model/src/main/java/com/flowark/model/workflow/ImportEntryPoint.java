package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.flowark.model.enums.HttpMethod;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Entry point of an imported workflow; systems are referenced by name.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportEntryPoint(
        @Schema(description = "Name of an existing system.",
                example = "API Gateway")
        String system,
        @Schema(description = "HTTP method.")
        HttpMethod method,
        @Schema(description = "API path.",
                example = "/api/v1/payments")
        String endpoint) {
}
