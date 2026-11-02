package com.flowark.model.investigation;

import com.flowark.model.enums.SystemType;
import java.util.List;

public record SystemLink(
        Long systemId,
        String systemName,
        SystemType systemType,
        String toolName,
        String url,
        String loginUrl,
        List<String> unresolvedVariables) {
}
