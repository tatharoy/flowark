package com.flowark.model.topology;

import jakarta.validation.Valid;
import java.util.List;

public record TopologyLayout(
        @Valid List<NodeLayout> nodes,
        @Valid Viewport viewport) {
}
