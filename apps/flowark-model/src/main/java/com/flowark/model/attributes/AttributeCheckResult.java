package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Whether the attributes of one system find its logs, per log tool that covers the system. "
        + "Shown once, never stored.")
public record AttributeCheckResult(
        @Schema(description = "System id.", example = "2")
        Long systemId,
        @Schema(description = "System name.", example = "Payment API")
        String systemName,
        @Schema(description = "Environment that was checked.", example = "3")
        Long environmentId,
        @Schema(description = "Minutes the searches looked back.", example = "1440")
        int windowMinutes,
        @Schema(description = "Why there is nothing to check for this system, when checks is empty: for example it is "
                + "not deployed in the environment, or no log tool covers it.",
                example = "No log tool covers this system", nullable = true)
        String message,
        @Schema(description = "One entry per log tool that covers the system.")
        List<AttributeCheckItem> checks) {
}
