package com.flowark.model.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;

/** A question in plain words, asked in Investigate. */
@Schema(description = "A question in plain words, for example \"what happened to PAY-123?\" or \"are my platforms "
        + "OK?\". The answer streams back as server-sent events. Optional fields pre-fill the scope.")
public record AskRequest(
        @Schema(description = "The question in plain words.", example = "what happened to ord-2026-7f3a?")
        @NotBlank @Size(max = 2000) String question,
        @Schema(description = "Environment to look at; required.", example = "3") @NotNull Long environmentId,
        @Schema(description = "Start of the time range (UTC). Defaults to one hour before timeTo.",
                example = "2026-11-05T09:00:00Z") Instant timeFrom,
        @Schema(description = "End of the time range (UTC). Defaults to now.", example = "2026-11-05T10:00:00Z")
        Instant timeTo,
        @Schema(description = "Optional identifier to pre-fill, as in Investigate's fields.",
                example = "ord-2026-7f3a") @Size(max = 500) String identifier,
        @Schema(description = "Optional workflow to pre-fill.", example = "1") Long workflowId,
        @Schema(description = "Optional system to pre-fill.", example = "2") Long systemId,
        @Schema(description = "Key of the saved prompt that was asked unchanged, so its stored query is used.",
                example = "p-4f1c2a9b7d3e4a10", nullable = true) @Size(max = 80) String promptKey,
        @Schema(description = "What was picked for each blank of the prompt, by the blank's name: system and "
                + "workflow names, ids as typed.", nullable = true)
        @Size(max = 10) Map<String, @Size(max = 500) String> promptValues) {

    /** A question in the person's own words. */
    public AskRequest(String question, Long environmentId, Instant timeFrom, Instant timeTo, String identifier,
                      Long workflowId, Long systemId) {
        this(question, environmentId, timeFrom, timeTo, identifier, workflowId, systemId, null, null);
    }
}
