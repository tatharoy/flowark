package com.flowark.model.attributes;

import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The final query and link of one tool entry and link kind for the chosen system, or "
        + "why there is none.")
public record ToolQuery(
        @Schema(description = "Tool id.",
                example = "1")
        Long toolId,
        @Schema(description = "Tool name.",
                example = "Splunk")
        String toolName,
        @Schema(description = "log_search, service, trace or problems.")
        LinkKind kind,
        @Schema(description = "Query text.",
                example = "index=\"payments\" correlationId=\"abc\"")
        String query,
        @Schema(description = "Deep link.",
                example = "https://splunk.example.com/...")
        String url,
        @Schema(description = "Why there is no query, when there is none.")
        MissingReason missing,
        @Schema(description = "Explanation of the missing reason.",
                example = "No trace tool has an address in dev")
        String detail,
        @Schema(description = "Problems such as conflicting values.")
        List<String> warnings) {
}
