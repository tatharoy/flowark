package com.flowark.model.workflow;

import java.util.List;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A connection as returned by the API.")
public record ConnectionDto(
        @Schema(description = "Connection identifier.",
                example = "11")
        Long id,
        @Schema(description = "Calling system id.",
                example = "2")
        Long fromSystemId,
        @Schema(description = "Calling system name.",
                example = "Payment API")
        String fromSystemName,
        @Schema(description = "Called system id.",
                example = "3")
        Long toSystemId,
        @Schema(description = "Called system name.",
                example = "Fraud Check Lambda")
        String toSystemName,
        @Schema(description = "How the systems communicate.")
        Protocol protocol,
        @Schema(description = "sync or async.")
        ConnectionMode mode,
        @Schema(description = "Edge label.",
                example = "POST /fraud/check")
        String label,
        @Schema(description = "What the call sends.")
        RequestSpec request,
        @Schema(description = "What the call returns.")
        ResponseSpec response,
        @Schema(description = "How the identifier changes across this call; absent when unmapped.")
        CorrelationMapping correlationMapping,
        @Schema(description = "Log hints.")
        LogHints logHints,
        @Schema(description = "Environments the call is limited to; empty means everywhere.",
                example = "[3]")
        List<Long> environmentIds) {
}
