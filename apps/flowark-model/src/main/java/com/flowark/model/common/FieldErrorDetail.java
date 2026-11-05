package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One problem found in a request.")
public record FieldErrorDetail(
        @Schema(description = "Request field the problem refers to; absent for problems that are not tied to a "
                + "field.",
                example = "name")
        String field,
        @Schema(description = "Human-readable explanation.",
                example = "must not be blank")
        String message) {
}
