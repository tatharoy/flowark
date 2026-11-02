package com.flowark.model.workflow;

import java.util.List;

public record WorkflowImportPreview(
        int total,
        List<WorkflowImportPreviewItem> workflows) {
}
