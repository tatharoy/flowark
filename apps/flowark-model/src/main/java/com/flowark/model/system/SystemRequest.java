package com.flowark.model.system;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

public record SystemRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        @NotNull SystemType type,
        @Size(max = 100) String framework,
        @Size(max = 100) String platform,
        @Size(max = 255) String team,
        Long toolId,
        @Size(max = 255) String logIndex,
        @Size(max = 255) String identifierField,
        @Size(max = 1000) @ValidHttpUrl String repositoryUrl,
        @Size(max = 100) String icon,
        Map<String, Object> metadata,
        Boundary boundary,
        @Valid ExternalInfo externalInfo,
        @NotEmpty Set<@NotNull Long> environmentIds) {
}
