package com.flowark.model.system;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import com.flowark.model.validation.ValidHttpUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

@Schema(description = "Create or update a system in the inventory: an application, database, broker or "
        + "other component that data flows through.")
public record SystemRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Payment API")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional free-text description.",
                example = "Creates and settles card payments")
        @Size(max = 2000) String description,
        @Schema(description = "Kind of system.")
        @NotNull SystemType type,
        @Schema(description = "Technology framework.",
                example = "Spring Boot")
        @Size(max = 100) String framework,
        @Schema(description = "Hosting platform.",
                example = "EKS")
        @Size(max = 100) String platform,
        @Schema(description = "Owning team.",
                example = "Payments")
        @Size(max = 255) String team,
        @Schema(description = "Optional. Tool that covers this system's logs; must belong to the product. "
                + "Without it, investigations report the system as having no link.",
                example = "1")
        Long toolId,
        @Schema(description = "Optional. Log index or source searched for this system. Leave out to search all "
                + "indexes.",
                example = "payments")
        @Size(max = 255) String logIndex,
        @Schema(description = "Optional. Log field that holds the identifier in this system's logs. Defaults to "
                + "correlationId when not set.",
                example = "orderId")
        @Size(max = 255) String identifierField,
        @Schema(description = "Optional source repository URL (http or https).",
                example = "https://git.example.com/payments/payment-api")
        @Size(max = 1000) @ValidHttpUrl String repositoryUrl,
        @Schema(description = "Optional icon identifier for the UI.",
                example = "server")
        @Size(max = 100) String icon,
        @Schema(description = "Optional free-form key/value properties.",
                example = "{\"region\": \"us-east-1\"}")
        Map<String, Object> metadata,
        @Schema(description = "internal (default) or external.")
        Boundary boundary,
        @Schema(description = "Contact details; only kept when boundary is external.")
        @Valid ExternalInfo externalInfo,
        @Schema(description = "Environments the system runs in (at least one); each must belong to the product.",
                example = "[1, 2, 3]")
        @NotEmpty Set<@NotNull Long> environmentIds) {
}
