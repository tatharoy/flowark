package com.flowark.model.investigation;

import com.flowark.model.enums.LinkKind;
import com.flowark.model.context.ContextField;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A deep link into a system's tool (mode A). A system with several tools gets one "
        + "link per tool.")
public record SystemLink(
        @Schema(description = "System identifier.",
                example = "2")
        Long systemId,
        @Schema(description = "System name.",
                example = "Payment API")
        String systemName,
        @Schema(description = "Coarse system category.",
                example = "application")
        String systemType,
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
        @Schema(description = "log_search, service, trace or problems. Absent means a log search.")
        LinkKind kind,
        @Schema(description = "The query text in the tool's syntax, to show and copy.",
                example = "index=\"payments\" correlationId=\"abc\"")
        String query) {

    public SystemLink(Long systemId, String systemName, String systemType, String toolName,
                      ToolCategory toolCategory, String region, String url, String loginUrl, String filters,
                      List<ContextField> context, List<String> unresolvedVariables, List<String> warnings) {
        this(systemId, systemName, systemType, toolName, toolCategory, region, url, loginUrl, filters, context,
                unresolvedVariables, warnings, null, null);
    }
}
