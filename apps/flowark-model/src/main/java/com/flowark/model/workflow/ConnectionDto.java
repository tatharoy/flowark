package com.flowark.model.workflow;

import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;

public record ConnectionDto(
        Long id,
        Long fromSystemId,
        String fromSystemName,
        Long toSystemId,
        String toSystemName,
        Protocol protocol,
        ConnectionMode mode,
        String label,
        RequestSpec request,
        ResponseSpec response,
        CorrelationMapping correlationMapping,
        LogHints logHints) {
}
