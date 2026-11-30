package com.flowark.model.settings;

import com.flowark.model.enums.ThemeMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Tier 1: what every team needs.")
public record EssentialSettings(
        @Schema(description = "Product name; changing it renames the product.",
                example = "Payments Platform")
        @NotBlank @Size(max = 255) String productName,
        @Schema(description = "Team names; duplicates are ignored.",
                example = "[\"Payments\", \"Orders\", \"SRE\"]")
        List<@NotBlank @Size(max = 255) String> teams,
        @Schema(description = "UI theme.")
        ThemeMode theme,
        @Schema(description = "Contact e-mail per team, keyed by team name. Teams without an entry have none.",
                example = "{\"Payments\": \"payments@example.com\"}")
        Map<@NotBlank @Size(max = 255) String, @Size(max = 255) String> teamEmails) {
}
