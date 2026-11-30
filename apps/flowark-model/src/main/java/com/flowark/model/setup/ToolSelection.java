package com.flowark.model.setup;

import com.flowark.model.validation.ValidHttpUrl;
import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "A tool chosen in wizard step 3.")
public record ToolSelection(
        @Schema(description = "Tool name.",
                example = "Splunk")
        @Size(max = 100) String name,
        @Schema(description = "Lowercase vendor key.",
                example = "splunk")
        @Pattern(regexp = "[a-z][a-z0-9_-]{0,49}") String vendor,
        @Schema(description = "Default http(s) address of the tool, used by every environment without its own "
                + "address. Addresses already set per environment are kept when the wizard completes.",
                example = "https://splunk.example.com")
        @Size(max = 1000) @ValidHttpUrl String baseUrl,
        @Schema(description = "What the tool is for; defaults to logging when omitted.",
                example = "logging")
        ToolCategory category) {
}
