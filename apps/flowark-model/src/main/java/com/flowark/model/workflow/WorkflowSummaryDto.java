package com.flowark.model.workflow;

import java.time.Instant;
import java.util.Set;

public record WorkflowSummaryDto(
        Long id,
        String name,
        String description,
        EntryPoint entryPoint,
        String entrySystemName,
        boolean favorite,
        Set<String> tags,
        int systemCount,
        int connectionCount,
        Instant updatedAt) {
}
