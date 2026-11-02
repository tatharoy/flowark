package com.flowark.model.topology;

import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;

public record TopologyEdge(
        Long connectionId,
        Long fromSystemId,
        Long toSystemId,
        Protocol protocol,
        ConnectionMode mode,
        String label,
        boolean hasCorrelationMapping) {
}
