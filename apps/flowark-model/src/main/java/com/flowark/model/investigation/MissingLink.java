package com.flowark.model.investigation;

import com.flowark.model.enums.MissingReason;
import com.flowark.model.enums.LinkKind;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A system for which no link could be produced.")
public record MissingLink(
        @Schema(description = "System identifier.",
                example = "6")
        Long systemId,
        @Schema(description = "System name.",
                example = "Stripe API")
        String systemName,
        @Schema(description = "Why there is no link, for example no tool, no base URL for the environment, or "
                + "the system does not run there.",
                example = "No tool configured for this system")
        String reason,
        @Schema(description = "Machine readable reason.")
        MissingReason code,
        @Schema(description = "The link kind that is missing.")
        LinkKind kind,
        @Schema(description = "The tool the link would have used, if any.",
                example = "Splunk")
        String toolName) {

    public MissingLink(Long systemId, String systemName, String reason) {
        this(systemId, systemName, reason, null, null, null);
    }
}
