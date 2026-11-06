package com.flowark.model.setup;

import com.flowark.model.validation.ValidHttpUrl;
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
        @Schema(description = "Absolute http(s) URL of the tool; applied to every environment when the wizard "
                + "completes.",
                example = "https://splunk.example.com")
        @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}
