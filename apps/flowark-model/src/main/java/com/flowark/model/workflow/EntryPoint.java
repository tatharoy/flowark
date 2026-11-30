package com.flowark.model.workflow;

import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.validation.HttpMethodForHttpEntries;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Where a workflow starts: the system that receives the call, how it is started (type) and the "
        + "endpoint for that type: a path with an HTTP method, a topic or queue, a cron expression, an event, a file "
        + "pattern, a table...")
@HttpMethodForHttpEntries
public record EntryPoint(
        @Schema(description = "System that receives the call or runs the job; must be one of the workflow's systems.",
                example = "2")
        @NotNull Long systemId,
        @Schema(description = "HTTP method. Required for http entry points and not allowed for any other type.",
                example = "POST")
        HttpMethod method,
        @Schema(description = "What starts the workflow, read according to the type: a path for http, a topic or "
                + "queue for message, a cron expression for schedule, and so on.",
                example = "/api/v1/payments")
        @NotBlank @Size(max = 1000) String endpoint,
        @Schema(description = "How the workflow starts. Optional on input: a missing type means http.",
                example = "http")
        EntryType type) {

    /** An http entry point. */
    public EntryPoint(Long systemId, HttpMethod method, String endpoint) {
        this(systemId, method, endpoint, EntryType.HTTP);
    }
}
