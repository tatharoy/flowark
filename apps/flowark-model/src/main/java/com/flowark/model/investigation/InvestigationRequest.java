package com.flowark.model.investigation;

import com.flowark.model.validation.AtLeastOneOf;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

@Schema(description = "Ask Flowark where a transaction went. Provide at least one of identifier, "
        + "workflowId or systemId, plus the environment. The mode is derived from what you "
        + "provide: identifier + workflow/system gives mode A, identifier only gives mode "
        + "B, workflow/system only gives mode C.")
@AtLeastOneOf({"identifier", "workflowId", "systemId"})
public record InvestigationRequest(
        @Schema(description = "Correlation ID, order number, transaction ID or other identifier to look for.",
                example = "ord-2026-7f3a")
        @Size(max = 500) String identifier,
        @Schema(description = "Limit the investigation to the systems of this workflow.",
                example = "1")
        Long workflowId,
        @Schema(description = "Limit the investigation to one system (must belong to the workflow when both are "
                + "given).",
                example = "2")
        Long systemId,
        @Schema(description = "Environment to investigate; required.",
                example = "3")
        @NotNull Long environmentId,
        @Schema(description = "Start of the time range (UTC). Defaults to one hour before timeTo.",
                example = "2026-11-05T09:00:00Z")
        Instant timeFrom,
        @Schema(description = "End of the time range (UTC). Defaults to now. Must be after timeFrom.",
                example = "2026-11-05T10:00:00Z")
        Instant timeTo) {
}
