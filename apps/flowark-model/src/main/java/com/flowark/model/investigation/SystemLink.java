package com.flowark.model.investigation;

import com.flowark.model.enums.SystemType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A deep link into a system's monitoring tool (modes A).")
public record SystemLink(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Kind of system.")
        SystemType systemType,
        @Schema(description = "Tool the link opens.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Deep link with the identifier, time range and index pre-filled.",
                example = "https://splunk.example.com/en-US/app/search/search?q=search%20index%3Dpayments%2"
                + "0orderId%3D%22ord-1%22")
        String url,
        @Schema(description = "The tool's base URL. Open it first to sign in, then use the deep link.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "Template tokens that could not be filled; they stay literal in the URL. Empty "
                + "when the link is complete.",
                example = "[]")
        List<String> unresolvedVariables) {
}
