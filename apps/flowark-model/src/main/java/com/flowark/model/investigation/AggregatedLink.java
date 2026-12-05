package com.flowark.model.investigation;

import com.flowark.model.context.ContextField;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A single search link of the product's default tool (mode B), using only "
        + "product-level fields.")
public record AggregatedLink(
        @Schema(description = "Tool the link opens.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Category of that tool.")
        ToolCategory toolCategory,
        @Schema(description = "Region the link was built for (multi-region environments), if any.",
                example = "eastus")
        String region,
        @Schema(description = "Deep link with the identifier, time range and filters pre-filled.",
                example = "https://splunk.example.com/en-US/app/search/search?q=...")
        String url,
        @Schema(description = "The tool's base URL. Open it first to sign in, then use the deep link.",
                example = "https://splunk.example.com")
        String loginUrl,
        @Schema(description = "The filter text added to the search from the attributes.",
                example = "kubernetes.cluster=\"aks-prod-cluster\" ")
        String filters,
        @Schema(description = "Every resolved field with its source layer, and whether it went into the query.")
        List<ContextField> context,
        @Schema(description = "Template tokens that could not be filled; they stay literal in the URL.",
                example = "[]")
        List<String> unresolvedVariables,
        @Schema(description = "Problems such as conflicting values or a missing default region.",
                example = "[]")
        List<String> warnings,
        @Schema(description = "The search text in the tool's own syntax, the query the link contains, to show and copy. "
                + "The agent service runs this text as it is.",
                example = "search correlationId=\"ord-2026-7f3a\"")
        String query) {

    public AggregatedLink(String toolName, ToolCategory toolCategory, String region, String url, String loginUrl,
                          String filters, List<ContextField> context, List<String> unresolvedVariables,
                          List<String> warnings) {
        this(toolName, toolCategory, region, url, loginUrl, filters, context, unresolvedVariables, warnings, null);
    }
}
