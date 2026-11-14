package com.flowark.model.topology;

import com.flowark.model.enums.Boundary;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A system node of the topology view.")
public record TopologyNode(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String name,
        @Schema(description = "Coarse system category.",
                example = "application")
        String type,
        @Schema(description = "internal or external.")
        Boundary boundary,
        @Schema(description = "True for the workflow's entry system.",
                example = "true")
        boolean entryPoint,
        @Schema(description = "Entry HTTP method; only set on the entry node of an http workflow.",
                example = "POST")
        String entryMethod,
        @Schema(description = "Entry endpoint (path, topic, cron expression...); only set on the entry node.",
                example = "/api/v1/payments")
        String entryEndpoint,
        @Schema(description = "Horizontal position: the saved one, or calculated automatically when none is "
                + "saved.",
                example = "340")
        double x,
        @Schema(description = "Vertical position, as for x.",
                example = "160")
        double y,
        @Schema(description = "Only when a topology is asked for one environment: false when the system is not "
                + "deployed there (it is still listed so the diagram can show it dimmed).",
                example = "true")
        Boolean deployed,
        @Schema(description = "How the workflow starts (http, message, schedule...); only set on the entry node.",
                example = "http")
        String entryType) {

    public TopologyNode(Long systemId, String name, String type, Boundary boundary, boolean entryPoint,
                        String entryMethod, String entryEndpoint, double x, double y) {
        this(systemId, name, type, boundary, entryPoint, entryMethod, entryEndpoint, x, y, null, null);
    }

    public TopologyNode(Long systemId, String name, String type, Boundary boundary, boolean entryPoint,
                        String entryMethod, String entryEndpoint, double x, double y, Boolean deployed) {
        this(systemId, name, type, boundary, entryPoint, entryMethod, entryEndpoint, x, y, deployed, null);
    }
}
