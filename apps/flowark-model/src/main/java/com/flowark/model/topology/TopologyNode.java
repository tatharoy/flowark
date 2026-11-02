package com.flowark.model.topology;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;

public record TopologyNode(
        Long systemId,
        String name,
        SystemType type,
        Boundary boundary,
        boolean entryPoint,
        String entryMethod,
        String entryEndpoint,
        double x,
        double y) {
}
