package com.flowark.model.tool;

import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import java.util.List;
import java.util.Map;

public record ToolDto(
        Long id,
        String name,
        ToolCategory category,
        ToolVendor vendor,
        String icon,
        String defaultIdentifierField,
        String defaultLogIndex,
        String searchUrlTemplate,
        Map<String, String> variables,
        List<ToolEnvironmentDto> environments) {
}
