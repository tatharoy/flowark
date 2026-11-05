package com.flowark.model.investigation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A single search link covering all indexes of the primary tool (mode B).")
public record AggregatedLink(
        @Schema(description = "Tool the link opens.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Search link with the identifier and time range pre-filled.",
                example = "https://splunk.example.com/en-US/app/search/search?q=search%20index%3D*%20correl"
                + "ationId%3D%22ord-1%22")
        String url,
        @Schema(description = "The tool's base URL for signing in first.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "Template tokens that could not be filled.",
                example = "[]")
        List<String> unresolvedVariables) {
}
