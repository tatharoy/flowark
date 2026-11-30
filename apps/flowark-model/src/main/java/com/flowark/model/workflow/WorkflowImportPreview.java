package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Preview of an import file. Nothing is saved.")
public record WorkflowImportPreview(
        @Schema(description = "Number of workflows found in the array.",
                example = "3")
        int total,
        @Schema(description = "One entry per workflow.")
        List<WorkflowImportPreviewItem> workflows) {
}
