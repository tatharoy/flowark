package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Set;

@Schema(description = "One workflow object inside an import JSON array. This is the format the AI "
        + "prompt template asks an AI tool to produce.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkflowImportItem(
        @Schema(description = "Workflow name.",
                example = "Create Payment")
        String name,
        @Schema(description = "Free-text description.",
                example = "Customer payment")
        String description,
        @Schema(description = "Where the flow starts.")
        ImportEntryPoint entryPoint,
        @Schema(description = "Labels.",
                example = "[\"payments\"]")
        Set<String> tags,
        @Schema(description = "Mark as favorite.",
                example = "false")
        boolean favorite,
        @Schema(description = "Names of the systems in the workflow; every name must already exist in the "
                + "inventory.",
                example = "[\"API Gateway\", \"Payment API\"]")
        List<String> systems,
        @Schema(description = "Connections between the named systems.")
        List<ImportConnection> connections) {
}
