package com.flowark.model.topology;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Everything a UI needs to draw a workflow diagram.")
public record TopologyView(
        @Schema(description = "Workflow identifier.",
                example = "1")
        Long workflowId,
        @Schema(description = "Workflow name.",
                example = "Create Payment")
        String workflowName,
        @Schema(description = "Systems, with the entry node flagged.")
        List<TopologyNode> nodes,
        @Schema(description = "Connections.")
        List<TopologyEdge> edges,
        @Schema(description = "Pan and zoom.")
        Viewport viewport) {
}
