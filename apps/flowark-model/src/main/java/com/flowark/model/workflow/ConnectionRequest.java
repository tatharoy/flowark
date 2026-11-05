package com.flowark.model.workflow;

import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "A directed connection between two systems of the workflow.")
public record ConnectionRequest(
        @Schema(description = "Calling system; must be one of the workflow's systems.",
                example = "2")
        @NotNull Long fromSystemId,
        @Schema(description = "Called system; must be one of the workflow's systems and different from the "
                + "caller.",
                example = "3")
        @NotNull Long toSystemId,
        @Schema(description = "How the systems communicate.")
        @NotNull Protocol protocol,
        @Schema(description = "sync (default) or async.")
        ConnectionMode mode,
        @Schema(description = "Short label shown on the edge.",
                example = "POST /fraud/check")
        @Size(max = 255) String label,
        @Schema(description = "What the call sends.")
        @Valid RequestSpec request,
        @Schema(description = "What the call returns.")
        @Valid ResponseSpec response,
        @Schema(description = "How the identifier changes across this call; leave out when unknown.")
        @Valid CorrelationMapping correlationMapping,
        @Schema(description = "Optional hints about what the call looks like in the logs.")
        @Valid LogHints logHints) {
}
