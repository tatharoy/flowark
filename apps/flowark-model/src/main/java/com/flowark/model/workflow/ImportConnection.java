package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Connection of an imported workflow; systems are referenced by name.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportConnection(
        @Schema(description = "Name of the calling system.",
                example = "API Gateway")
        String from,
        @Schema(description = "Name of the called system.",
                example = "Payment API")
        String to,
        @Schema(description = "How the systems communicate.")
        Protocol protocol,
        @Schema(description = "sync (default) or async.")
        ConnectionMode mode,
        @Schema(description = "Edge label.",
                example = "POST /payments")
        String label,
        @Schema(description = "What the call sends.")
        RequestSpec request,
        @Schema(description = "What the call returns.")
        ResponseSpec response,
        @Schema(description = "How the identifier changes across this call.")
        CorrelationMapping correlationMapping,
        @Schema(description = "Optional log hints.")
        LogHints logHints) {
}
