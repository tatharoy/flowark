package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A parameter passed on a call, used as a search term and to know which fields to "
        + "mask for AI later.")
public record LogParam(
        @Schema(description = "Parameter name as it appears in logs.",
                example = "orderId")
        String name,
        @Schema(description = "Where it travels: body, query, path or messageKey.",
                example = "body")
        String location,
        @Schema(description = "Optional sensitivity marker: PII, PCI or PHI.",
                example = "PII")
        String ppiCategory) {
}
