package com.flowark.model.workflow;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record WorkflowImportRequest(
        @NotBlank @Size(max = 2000000) String content,
        List<Integer> selectedIndexes) {
}
