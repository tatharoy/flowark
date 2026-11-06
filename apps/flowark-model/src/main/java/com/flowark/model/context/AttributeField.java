package com.flowark.model.context;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "One field a tool searches with, as the tool knows it. It applies to every "
        + "environment unless an environment is given, and only to the given region when a "
        + "region is set.")
public record AttributeField(
        @Schema(description = "Environment name this value applies to (alternative to environmentId). Leave out "
                + "for all environments.",
                example = "prod")
        @Size(max = 255) String environment,
        @Schema(description = "Environment id this value applies to. Leave out for all environments.",
                example = "2")
        Long environmentId,
        @Schema(description = "Only for multi-region environments: the region (a platform location name) this "
                + "value applies to.",
                example = "eastus")
        @Size(min = 1, max = 100) String region,
        @Schema(description = "Field name as the tool knows it: a log field for a log aggregator, a tag for an "
                + "APM.",
                example = "kubernetes.cluster")
        @NotBlank @Pattern(regexp = "[A-Za-z_][A-Za-z0-9_.-]{0,127}") String name,
        @Schema(description = "The value to search for.",
                example = "aks-prod-cluster")
        @NotNull @Size(max = 500) String value) {
}
