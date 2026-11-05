package com.flowark.model.topology;

import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A directed edge of the topology view.")
public record TopologyEdge(
        @Schema(description = "Connection identifier.",
                example = "11")
        Long connectionId,
        @Schema(description = "Calling system.",
                example = "2")
        Long fromSystemId,
        @Schema(description = "Called system.",
                example = "3")
        Long toSystemId,
        @Schema(description = "How the systems communicate.")
        Protocol protocol,
        @Schema(description = "sync or async.")
        ConnectionMode mode,
        @Schema(description = "Edge label.",
                example = "POST /fraud/check")
        String label,
        @Schema(description = "False means the UI should show a warning icon on this edge.",
                example = "true")
        boolean hasCorrelationMapping) {
}
