package com.flowark.model.workflow;

import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "How one workflow of an import file would be handled.")
public record WorkflowImportPreviewItem(
        @Schema(description = "Zero-based position in the array.",
                example = "0")
        int index,
        @Schema(description = "Workflow name.",
                example = "Create Payment")
        String name,
        @Schema(description = "Entry point HTTP method; only for http entry points.")
        HttpMethod method,
        @Schema(description = "Entry point endpoint: a path, a topic, a cron expression... according to the entry type.",
                example = "/payments")
        String endpoint,
        @Schema(description = "Distinct systems referenced.",
                example = "4")
        int systemCount,
        @Schema(description = "Connections defined.",
                example = "3")
        int connectionCount,
        @Schema(description = "Referenced systems that are not in the inventory. Workflows with missing systems "
                + "are not imported; Flowark never creates systems for you.",
                example = "[\"Ghost Service\"]")
        List<String> missingSystems,
        @Schema(description = "Other problems, such as a duplicate workflow name or a missing entry point.",
                example = "[\"A workflow named Create Payment already exists\"]")
        List<String> errors,
        @Schema(description = "How the workflow starts.",
                example = "http")
        EntryType entryType) {
}
