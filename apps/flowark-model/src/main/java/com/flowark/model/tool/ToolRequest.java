package com.flowark.model.tool;

import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public record ToolRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull ToolCategory category,
        @NotNull ToolVendor vendor,
        @Size(max = 100) String icon,
        @Size(max = 255) String defaultIdentifierField,
        @Size(max = 255) String defaultLogIndex,
        @Size(max = 2000) String searchUrlTemplate,
        Map<String, String> variables,
        @Valid List<ToolEnvironmentDto> environments) {
}
