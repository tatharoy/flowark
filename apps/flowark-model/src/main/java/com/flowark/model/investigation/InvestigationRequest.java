package com.flowark.model.investigation;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.validation.AtLeastOneOf;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

@Schema(description = "Ask Flowark where a transaction went. Provide at least one of identifier, "
        + "workflowId or systemId, plus the environment. The mode is derived from what you "
        + "provide: identifier + workflow/system gives mode A, identifier only gives mode "
        + "B, workflow/system only gives mode C.")
@AtLeastOneOf({"identifier", "workflowId", "systemId"})
public record InvestigationRequest(
        @Schema(description = "Correlation ID, order number, transaction ID or other identifier to look for.",
                example = "ord-2026-7f3a")
        @Size(max = 500) String identifier,
        @Schema(description = "Limit the investigation to the systems of this workflow; its attributes are "
                + "applied too.",
                example = "1")
        Long workflowId,
        @Schema(description = "Limit the investigation to one system (must belong to the workflow when both are "
                + "given).",
                example = "2")
        Long systemId,
        @Schema(description = "Environment to investigate; required.",
                example = "3")
        @NotNull Long environmentId,
        @Schema(description = "Only for multi-region environments: the region to use. Left out, the platform's "
                + "default location is used.",
                example = "eastus")
        @Size(max = 100) String region,
        @Schema(description = "Field names to leave out of the query for this run (they are still listed in the "
                + "context).",
                example = "[\"kubernetes.namespace\"]")
        List<@NotBlank @Size(max = 128) String> excludeFields,
        @Schema(description = "Start of the time range (UTC). Defaults to one hour before timeTo.",
                example = "2026-11-05T09:00:00Z")
        Instant timeFrom,
        @Schema(description = "End of the time range (UTC). Defaults to now. Must be after timeFrom.",
                example = "2026-11-05T10:00:00Z")
        Instant timeTo,
        @Schema(description = "Which kind of identifier the value is: correlation_id (default) or object_id. The "
                + "matching field carries it in the query.",
                example = "correlation_id")
        AttributeRole identifierRole,
        @Schema(description = "When true, every log search also filters for errors (the level field, or the vendor "
                + "default). Health, trace and problems links are unchanged.",
                example = "false")
        Boolean errorsOnly,
        @Schema(description = "When true, links are also built for systems that are not deployed in the environment "
                + "(by default they are reported as not deployed and have no links).",
                example = "false")
        Boolean showUndeployed) {

    public InvestigationRequest(String identifier, Long workflowId, Long systemId, Long environmentId,
                                String region, List<String> excludeFields, Instant timeFrom, Instant timeTo) {
        this(identifier, workflowId, systemId, environmentId, region, excludeFields, timeFrom, timeTo, null,
                null, null);
    }
}
