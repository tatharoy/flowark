package com.flowark.model.investigation;

import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A link or reason that covers a whole workflow rather than one system: the "
        + "whole-transaction trace, one log search over every system of the workflow, or a "
        + "problems page for its services.")
public record WorkflowLink(
        @Schema(description = "log_search, service, trace or problems.")
        LinkKind kind,
        @Schema(description = "Tool the link opens.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Category of that tool.")
        ToolCategory toolCategory,
        @Schema(description = "Deep link; absent when the link is missing.",
                example = "https://splunk.example.com/...")
        String url,
        @Schema(description = "The tool base URL.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "The query text the link contains, to show and copy.",
                example = "index=\"payments\" correlationId=\"abc\"")
        String query,
        @Schema(description = "Systems the link covers.")
        List<Long> systemIds,
        @Schema(description = "Service names a problems link covers.")
        List<String> services,
        @Schema(description = "Problems such as conflicting values.")
        List<String> warnings,
        @Schema(description = "Why there is no link, when there is none.")
        MissingReason missing,
        @Schema(description = "Explanation of the missing reason.",
                example = "No trace tool has an address in dev")
        String detail) {
}
