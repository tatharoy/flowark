package com.flowark.model.system;

import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Operational contact details for an external (third-party) system, so support "
        + "knows who to reach during an incident. Only stored when boundary is external.")
public record ExternalInfo(
        @Schema(description = "Team or company that owns the system.",
                example = "Stripe Support")
        @Size(max = 255) String ownerTeam,
        @Schema(description = "Person or mailbox to contact.",
                example = "support@stripe.example.com")
        @Size(max = 255) String pointOfContact,
        @Schema(description = "Chat channel, phone line or ticket queue for escalation.",
                example = "#vendor-stripe")
        @Size(max = 255) String escalationChannel,
        @Schema(description = "Link to the vendor's documentation or status page.",
                example = "https://docs.stripe.example.com/api")
        @Size(max = 1000) @ValidHttpUrl String documentationUrl,
        @Schema(description = "Agreed service level.",
                example = "99.99% monthly")
        @Size(max = 255) String sla,
        @Schema(description = "Vendor name.",
                example = "Stripe")
        @Size(max = 255) String vendorName,
        @Schema(description = "Free-text notes such as escalation rules.",
                example = "Open a P1 ticket for charge failures lasting more than 5 minutes.")
        @Size(max = 2000) String notes) {
}
