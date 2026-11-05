package com.flowark.model.system;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import com.flowark.model.environment.EnvironmentDto;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Schema(description = "A system as returned by the API.")
public record SystemDto(
        @Schema(description = "System identifier.",
                example = "5")
        Long id,
        @Schema(description = "Display name.",
                example = "Payment API")
        String name,
        @Schema(description = "Free-text description.",
                example = "Creates and settles card payments")
        String description,
        @Schema(description = "Kind of system.")
        SystemType type,
        @Schema(description = "Technology framework.",
                example = "Spring Boot")
        String framework,
        @Schema(description = "Hosting platform.",
                example = "EKS")
        String platform,
        @Schema(description = "Owning team.",
                example = "Payments")
        String team,
        @Schema(description = "Covering tool, if any.",
                example = "1")
        Long toolId,
        @Schema(description = "Name of the covering tool.",
                example = "Splunk")
        String toolName,
        @Schema(description = "Log index or source.",
                example = "payments")
        String logIndex,
        @Schema(description = "Log field holding the identifier.",
                example = "orderId")
        String identifierField,
        @Schema(description = "Source repository URL.",
                example = "https://git.example.com/payments/payment-api")
        String repositoryUrl,
        @Schema(description = "Icon identifier.",
                example = "server")
        String icon,
        @Schema(description = "Free-form properties.",
                example = "{\"region\": \"us-east-1\"}")
        Map<String, Object> metadata,
        @Schema(description = "internal or external.")
        Boundary boundary,
        @Schema(description = "Contact details for external systems.")
        ExternalInfo externalInfo,
        @Schema(description = "Environments the system runs in.")
        List<EnvironmentDto> environments,
        @Schema(description = "Creation time (UTC).",
                example = "2026-11-05T10:15:30Z")
        Instant createdAt) {
}
