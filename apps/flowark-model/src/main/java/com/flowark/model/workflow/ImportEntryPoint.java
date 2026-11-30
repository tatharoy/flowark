package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Entry point of an imported workflow; systems are referenced by name.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportEntryPoint(
        @Schema(description = "Name of an existing system.",
                example = "API Gateway")
        String system,
        @Schema(description = "HTTP method; only for http entry points.",
                example = "POST")
        HttpMethod method,
        @Schema(description = "Path, topic or queue, cron expression... according to the type.",
                example = "/api/v1/payments")
        String endpoint,
        @Schema(description = "How the workflow starts; a missing type means http.",
                example = "http")
        EntryType type) {

    /** An http entry point. */
    public ImportEntryPoint(String system, HttpMethod method, String endpoint) {
        this(system, method, endpoint, EntryType.HTTP);
    }
}
