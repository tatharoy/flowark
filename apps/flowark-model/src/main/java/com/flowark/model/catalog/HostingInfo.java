package com.flowark.model.catalog;

import com.flowark.model.enums.HostingKind;
import com.flowark.model.enums.LinkKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One way a vendor's tool can be hosted (SaaS or self-hosted), recognised from the tool's "
        + "address. Flowark detects it per environment and builds that hosting's links; the user never picks a "
        + "dialect version. The Tools screen shows the label of the hosting the address matches.")
public record HostingInfo(
        @Schema(description = "Key of the hosting within the vendor.",
                example = "saas")
        String id,
        @Schema(description = "Whether the vendor hosts the tool or the organization runs it.",
                example = "saas")
        HostingKind kind,
        @Schema(description = "What the user sees, in their words.",
                example = "Dynatrace SaaS")
        String label,
        @Schema(description = "A caveat shown with the label, for example that its links are not verified yet. Null "
                + "when there is none.",
                example = "Links not verified against a Managed server yet")
        String note,
        @Schema(description = "Regular expressions (case-insensitive, matched anywhere in the address) that select "
                + "this hosting. Empty for the default hosting.",
                example = "[\"^https?://[^/]+\\\\.apps\\\\.dynatrace\\\\.com\"]")
        List<String> addressPatterns,
        @Schema(description = "True for the hosting used when no pattern of the vendor matches the address.",
                example = "true")
        boolean defaultHosting,
        @Schema(description = "Link kinds Flowark builds for this hosting.")
        List<LinkKind> links,
        @Schema(description = "Example links of this hosting, one per link kind where it has one.")
        List<DialectExample> examples) {
}
