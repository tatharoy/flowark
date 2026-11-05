package com.flowark.model.investigation;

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
        String reason) {
}
