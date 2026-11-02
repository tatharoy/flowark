package com.flowark.model.workflow;

import com.flowark.model.enums.HttpMethod;
import java.util.List;

public record WorkflowImportPreviewItem(
        int index,
        String name,
        HttpMethod method,
        String endpoint,
        int systemCount,
        int connectionCount,
        List<String> missingSystems,
        List<String> errors) {
}
