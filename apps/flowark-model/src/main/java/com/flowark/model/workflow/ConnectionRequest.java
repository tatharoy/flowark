package com.flowark.model.workflow;

import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.Protocol;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ConnectionRequest(
        @NotNull Long fromSystemId,
        @NotNull Long toSystemId,
        @NotNull Protocol protocol,
        ConnectionMode mode,
        @Size(max = 255) String label,
        @Valid RequestSpec request,
        @Valid ResponseSpec response,
        @Valid CorrelationMapping correlationMapping,
        @Valid LogHints logHints) {
}
