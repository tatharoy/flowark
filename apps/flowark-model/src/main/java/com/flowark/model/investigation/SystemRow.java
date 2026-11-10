package com.flowark.model.investigation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One system of an investigation, in flow order, with whether it is deployed in the "
        + "chosen environment. A system that is not deployed is kept (links are still built) so "
        + "the screen can warn and offer to show them.")
public record SystemRow(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Coarse system category.",
                example = "application")
        String systemType,
        @Schema(description = "Platform the system runs on.",
                example = "Azure Greenfield AKS cluster")
        String platformName,
        @Schema(description = "False when the system (or its platform) is not deployed in the chosen environment.",
                example = "true")
        boolean deployed,
        @Schema(description = "Names of the environments the system is deployed in.")
        List<String> deployedIn,
        @Schema(description = "True for systems outside the organisation (no links are built).",
                example = "false")
        boolean external,
        @Schema(description = "For a system without its own logs inside a workflow: the calling systems whose logs "
                + "show its activity.")
        List<Long> logsFromSystemIds,
        @Schema(description = "Problems such as not deployed in this environment.")
        List<String> warnings) {
}
