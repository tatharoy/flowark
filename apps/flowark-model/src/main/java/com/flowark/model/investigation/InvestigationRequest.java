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
        Boolean showUndeployed,
        @Schema(description = "When true, a log search looks for the identifier in its field (exact, when one is mapped or "
                + "the vendor has a standard one) OR as free text in the log message, in one query, because object ids "
                + "are often only in the message text. Used by the agent's `any` identifier kind. Absent or false: the "
                + "identifier is searched as its kind says.",
                example = "false")
        Boolean searchAnywhere,
        @Schema(description = "The correlation id the agent resolved from the identifier (an object id usually appears in "
                + "logs next to the correlation id that follows the whole request). Trace links search this id instead of "
                + "the identifier, because traces carry the correlation id and rarely the object id. Absent: trace links "
                + "use the identifier as its kind says.",
                example = "gen-134521-5-order")
        @Size(max = 200) String correlationId) {

    public InvestigationRequest(String identifier, Long workflowId, Long systemId, Long environmentId, String region,
                                List<String> excludeFields, Instant timeFrom, Instant timeTo,
                                AttributeRole identifierRole, Boolean errorsOnly, Boolean showUndeployed) {
        this(identifier, workflowId, systemId, environmentId, region, excludeFields, timeFrom, timeTo, identifierRole,
                errorsOnly, showUndeployed, null, null);
    }

    public InvestigationRequest(String identifier, Long workflowId, Long systemId, Long environmentId, String region,
                                List<String> excludeFields, Instant timeFrom, Instant timeTo,
                                AttributeRole identifierRole, Boolean errorsOnly, Boolean showUndeployed,
                                Boolean searchAnywhere) {
        this(identifier, workflowId, systemId, environmentId, region, excludeFields, timeFrom, timeTo, identifierRole,
                errorsOnly, showUndeployed, searchAnywhere, null);
    }

    public InvestigationRequest(String identifier, Long workflowId, Long systemId, Long environmentId,
                                String region, List<String> excludeFields, Instant timeFrom, Instant timeTo) {
        this(identifier, workflowId, systemId, environmentId, region, excludeFields, timeFrom, timeTo, null,
                null, null);
    }
}
