package com.flowark.model.workflow;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;

public record WorkflowSystemRef(
        Long systemId,
        String name,
        SystemType type,
        Boundary boundary,
        int sortOrder) {
}
