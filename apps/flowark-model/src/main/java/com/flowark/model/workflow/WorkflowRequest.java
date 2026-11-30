package com.flowark.model.workflow;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.topology.TopologyLayout;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Schema(description = "Create or update a workflow: one API path through the distributed system, from "
        + "its entry point through the systems it touches.")
public record WorkflowRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Create Payment")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional free-text description.",
                example = "Customer payment from gateway to settlement")
        @Size(max = 2000) String description,
        @Schema(description = "Where the flow starts.")
        @NotNull @Valid EntryPoint entryPoint,
        @Schema(description = "Mark as a favorite for quick access.",
                example = "true")
        boolean favorite,
        @Schema(description = "Optional labels for filtering.",
                example = "[\"payments\", \"critical\"]")
        Set<@NotBlank @Size(max = 50) String> tags,
        @Schema(description = "Systems the request passes through (at least one, including the entry system), "
                + "in display order.",
                example = "[2, 3, 4]")
        @NotEmpty List<@NotNull Long> systemIds,
        @Schema(description = "Connections between the listed systems. On update, omit to keep existing "
                + "connections (those touching removed systems are dropped).")
        @Valid List<ConnectionRequest> connections,
        @Schema(description = "Optional saved canvas layout (node positions and viewport).")
        @Valid TopologyLayout topology,
        @Schema(description = "Attribute entries that apply when this workflow is investigated (after the "
                + "system's own).")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Static dashboards of the workflow; they are implicitly tagged to it.")
        @Size(max = 200) @Valid List<Dashboard> dashboards,
        @Schema(description = "Free-form informational key/value pairs.")
        Map<String, Object> metadata) {
}
