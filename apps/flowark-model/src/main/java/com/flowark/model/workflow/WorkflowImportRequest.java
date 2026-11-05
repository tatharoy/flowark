package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "A JSON array of workflows to preview or import.")
public record WorkflowImportRequest(
        @Schema(description = "The JSON text. It must be an array of workflow objects.",
                example = "[{\"name\":\"Create Payment\",\"entryPoint\":{\"system\":\"API "
                + "Gateway\",\"method\":\"POST\",\"endpoint\":\"/payments\"},\"systems\":[\"API "
                + "Gateway\",\"Payment API\"],\"connections\":[{\"from\":\"API Gateway\",\"to\":\"Payment "
                + "API\",\"protocol\":\"http\"}]}]")
        @NotBlank @Size(max = 2000000) String content,
        @Schema(description = "Zero-based positions of the workflows to import. Omit or leave empty to import "
                + "all. Ignored by the preview.",
                example = "[0, 2]")
        List<Integer> selectedIndexes) {
}
