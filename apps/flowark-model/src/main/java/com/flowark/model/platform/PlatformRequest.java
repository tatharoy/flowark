package com.flowark.model.platform;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.PlatformType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Schema(description = "Create or update a platform: where systems run (a cloud cluster, a SaaS service, "
        + "an on-premise installation). Platforms are reusable by many systems.")
public record PlatformRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Azure Greenfield AKS cluster")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional description.",
                example = "Shared AKS cluster for payments")
        @Size(max = 2000) String description,
        @Schema(description = "How it is deployed: cloud, saas, on-prem or other.")
        @NotNull DeploymentModel deploymentModel,
        @Schema(description = "Cloud provider; required for cloud platforms and not allowed otherwise.")
        CloudProvider provider,
        @Schema(description = "Regions or data centres. At most one is the default.")
        @Size(max = 50) @Valid List<Location> locations,
        @Schema(description = "Runtime technology, if any.")
        PlatformType type,
        @Schema(description = "Environments the platform exists in; empty means all. Systems on it are "
                + "available in the same environments.",
                example = "[1, 2]")
        Set<@NotNull Long> environmentIds,
        @Schema(description = "Typed attribute entries used when building links for systems on this platform.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Static dashboards for the platform.")
        @Size(max = 200) @Valid List<Dashboard> dashboards,
        @Schema(description = "Free-form informational key/value pairs. Never used in queries.")
        Map<String, Object> metadata) {
}
