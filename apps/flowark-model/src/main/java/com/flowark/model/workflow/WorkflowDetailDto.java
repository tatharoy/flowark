package com.flowark.model.workflow;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.topology.TopologyLayout;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Schema(description = "A complete workflow with its systems, connections and warnings.")
public record WorkflowDetailDto(
        @Schema(description = "Workflow identifier.",
                example = "1")
        Long id,
        @Schema(description = "Display name.",
                example = "Create Payment")
        String name,
        @Schema(description = "Free-text description.",
                example = "Customer payment from gateway to settlement")
        String description,
        @Schema(description = "Where the flow starts.")
        EntryPoint entryPoint,
        @Schema(description = "Name of the entry system.",
                example = "API Gateway")
        String entrySystemName,
        @Schema(description = "True when marked as a favorite.",
                example = "true")
        boolean favorite,
        @Schema(description = "Labels.",
                example = "[\"critical\", \"payments\"]")
        Set<String> tags,
        @Schema(description = "Systems in display order.")
        List<WorkflowSystemRef> systems,
        @Schema(description = "Connections between the systems.")
        List<ConnectionDto> connections,
        @Schema(description = "Saved canvas layout, if any.")
        TopologyLayout topology,
        @Schema(description = "Non-blocking problems, for example connections without a correlation mapping.")
        List<WorkflowWarning> warnings,
        @Schema(description = "Workflow attribute entries.")
        List<AttributeEntry> attributes,
        @Schema(description = "Workflow dashboards.")
        List<Dashboard> dashboards,
        @Schema(description = "Informational key/value pairs.")
        Map<String, Object> metadata,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt,
        @Schema(description = "Last update time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant updatedAt) {
}
