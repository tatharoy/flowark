package com.flowark.model.system;

import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.constraints.Size;

public record ExternalInfo(
        @Size(max = 255) String ownerTeam,
        @Size(max = 255) String pointOfContact,
        @Size(max = 255) String escalationChannel,
        @Size(max = 1000) @ValidHttpUrl String documentationUrl,
        @Size(max = 255) String sla,
        @Size(max = 255) String vendorName,
        @Size(max = 2000) String notes) {
}
