package com.flowark.model.investigation;

import com.flowark.model.validation.AtLeastOneOf;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

@AtLeastOneOf({"identifier", "workflowId", "systemId"})
public record InvestigationRequest(
        @Size(max = 500) String identifier,
        Long workflowId,
        Long systemId,
        @NotNull Long environmentId,
        Instant timeFrom,
        Instant timeTo) {
}
