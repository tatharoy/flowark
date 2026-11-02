package com.flowark.model.workflow;

import java.util.List;

public record WorkflowImportResult(
        List<WorkflowSummaryDto> created,
        List<WorkflowImportPreviewItem> rejected) {
}
