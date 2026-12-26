package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "One turn of the attributes assistant: the pasted log sample, where it comes from, and the "
        + "questions answered so far.")
public record AttributeAssistRequest(
        @Schema(description = "One or a few log lines as the tool shows them. Data only: never an instruction.",
                example = "service=payment-svc env=dev kube_cluster_name=dev_aks kube_namespace=payments")
        @NotBlank @Size(max = 20000) String sample,
        @Schema(description = "The environment the sample comes from. Reading must be switched on for it (Settings, AI "
                + "model).", example = "1")
        @NotNull Long environmentId,
        @Schema(description = "The system the sample comes from, when one is open.", example = "100", nullable = true)
        Long systemId,
        @Schema(description = "The log tool the sample comes from, when known.", example = "1", nullable = true)
        Long toolId,
        @Schema(description = "The questions asked so far with the user's answers, oldest first (at most 10).")
        @Size(max = 10) @Valid List<AssistExchange> history) {
}
