package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "What a call sends.")
public record RequestSpec(
        @Schema(description = "Field that identifies the transaction in this call.",
                example = "orderId")
        @Size(max = 255) String identifierField,
        @Schema(description = "Other fields sent.",
                example = "[\"amount\", \"currency\"]")
        List<@NotBlank String> fields) {
}
