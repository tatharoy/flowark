package com.flowark.model.catalog;

import com.flowark.model.enums.LinkKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A vendor the link engine knows: the link kinds it offers and its version. The Tools "
        + "step offers only these link options for the vendor.")
public record DialectInfo(
        @Schema(description = "Lowercase vendor key.",
                example = "splunk")
        String vendor,
        @Schema(description = "Display label.",
                example = "Splunk Enterprise / Splunk Cloud")
        String label,
        @Schema(description = "Semantic version of the dialect.",
                example = "1.0.0")
        String version,
        @Schema(description = "Other vendor keys that map to this dialect.")
        List<String> aliases,
        @Schema(description = "Link kinds the vendor offers.")
        List<LinkKind> links,
        @Schema(description = "Example links the dialect builds, one per link kind where it has one. Empty for a "
                + "vendor without published examples.")
        List<DialectExample> examples,
        @Schema(description = "How the vendor's tool can be hosted, each recognised from the tool address. Empty for "
                + "a vendor whose links do not depend on it. `label`, `links` and `examples` above describe the "
                + "default hosting.")
        List<HostingInfo> hostings) {
}
