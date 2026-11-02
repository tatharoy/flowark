package com.flowark.model.workflow;

import com.flowark.model.topology.TopologyLayout;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;

public record WorkflowRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        @NotNull @Valid EntryPoint entryPoint,
        boolean favorite,
        Set<@NotBlank @Size(max = 50) String> tags,
        @NotEmpty List<@NotNull Long> systemIds,
        @Valid List<ConnectionRequest> connections,
        @Valid TopologyLayout topology) {
}
