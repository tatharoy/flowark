package com.flowark.model.workflow;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record RequestSpec(
        @Size(max = 255) String identifierField,
        List<@NotBlank String> fields) {
}
