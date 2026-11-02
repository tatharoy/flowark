package com.flowark.model.topology;

import java.util.List;

public record TopologyView(
        Long workflowId,
        String workflowName,
        List<TopologyNode> nodes,
        List<TopologyEdge> edges,
        Viewport viewport) {
}
