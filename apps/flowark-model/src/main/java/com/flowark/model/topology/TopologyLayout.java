package com.flowark.model.topology;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import java.util.List;

@Schema(description = "Saved canvas layout of a workflow.")
public record TopologyLayout(
        @Schema(description = "Node positions.")
        @Valid List<NodeLayout> nodes,
        @Schema(description = "Pan and zoom.")
        @Valid Viewport viewport) {
}
