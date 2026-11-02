package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Set;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkflowImportItem(
        String name,
        String description,
        ImportEntryPoint entryPoint,
        Set<String> tags,
        boolean favorite,
        List<String> systems,
        List<ImportConnection> connections) {
}
