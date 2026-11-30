package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Outcome of a workflow import.")
public record WorkflowImportResult(
        @Schema(description = "Workflows that were created.")
        List<WorkflowSummaryDto> created,
        @Schema(description = "Selected workflows that were not imported, with the reasons.")
        List<WorkflowImportPreviewItem> rejected,
        @Schema(description = "Names of systems created because they were missing from the inventory.")
        List<String> createdSystems) {
}
