package com.flowark.model.investigation;

import java.util.List;

public record AggregatedLink(
        String toolName,
        String url,
        String loginUrl,
        List<String> unresolvedVariables) {
}
