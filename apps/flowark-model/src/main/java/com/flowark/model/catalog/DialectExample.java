package com.flowark.model.catalog;

import com.flowark.model.enums.LinkKind;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One real example of a link a vendor dialect builds, taken from the dialect's golden "
        + "examples. The Tools screen shows it so a user sees what the built-in link looks like before using it.")
public record DialectExample(
        @Schema(description = "Which kind of link the example is.",
                example = "log_search")
        LinkKind kind,
        @Schema(description = "What the example demonstrates, in words.",
                example = "log search by correlation id with environment, platform and system fields")
        String name,
        @Schema(description = "The tool address the example was built for. The Tools screen swaps it for the address "
                + "the user entered.",
                example = "https://splunk.example.com")
        String address,
        @Schema(description = "The vendor's own query the link carries (empty when the link carries none).",
                example = "search index=\"payments\" correlationId=\"corr-abc-123\"")
        String query,
        @Schema(description = "The deep link the dialect builds for the example.",
                example = "https://splunk.example.com/en-US/app/search/search?q=search%20index%3D%22payments%22")
        String url) {
}
