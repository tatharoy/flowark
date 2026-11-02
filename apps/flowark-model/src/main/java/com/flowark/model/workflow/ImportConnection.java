package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportConnection(
        String from,
        String to,
        Protocol protocol,
        ConnectionMode mode,
        String label,
        RequestSpec request,
        ResponseSpec response,
        CorrelationMapping correlationMapping,
        LogHints logHints) {
}
