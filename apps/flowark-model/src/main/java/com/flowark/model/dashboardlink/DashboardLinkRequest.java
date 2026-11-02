package com.flowark.model.dashboardlink;

import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record DashboardLinkRequest(
        @NotNull Long systemId,
        @NotNull Long environmentId,
        Long workflowId,
        Long toolId,
        @NotBlank @Size(max = 255) String name,
        @NotBlank @Size(max = 2000) @ValidHttpUrl String url,
        @Size(max = 2000) String description,
        @PositiveOrZero Integer sortOrder) {
}
