package com.flowark.model.workflow;

import com.flowark.model.topology.TopologyLayout;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public record WorkflowDetailDto(
        Long id,
        String name,
        String description,
        EntryPoint entryPoint,
        String entrySystemName,
        boolean favorite,
        Set<String> tags,
        List<WorkflowSystemRef> systems,
        List<ConnectionDto> connections,
        TopologyLayout topology,
        List<WorkflowWarning> warnings,
        Instant createdAt,
        Instant updatedAt) {
}
