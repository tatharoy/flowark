package com.flowark.model.system;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@Schema(description = "Create or update a system in the inventory: an application, database, broker or "
        + "other component that data flows through. It runs on exactly one platform.")
public record SystemRequest(
        @Schema(description = "Display name; unique within the product, case-insensitive.",
                example = "Payment API")
        @NotBlank @Size(max = 255) String name,
        @Schema(description = "Optional free-text description.",
                example = "Creates and settles card payments")
        @Size(max = 2000) String description,
        @Schema(description = "The platform the system runs on. The system is available in the platform's "
                + "environments.",
                example = "1")
        @NotNull Long platformId,
        @Schema(description = "Coarse lowercase category: application, database, messaging, ... Technology "
                + "details go in metadata.",
                example = "application")
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9_-]{0,49}") String type,
        @Schema(description = "Typed attribute entries: fields per tool used when building links. An entry with "
                + "a toolId binds that tool to the system; without any, the product's default tool "
                + "is used.")
        @Size(max = 50) @Valid List<AttributeEntry> attributes,
        @Schema(description = "Static dashboards for the system.")
        @Size(max = 200) @Valid List<Dashboard> dashboards,
        @Schema(description = "Free-form informational key/value pairs (owner, language, framework, version, "
                + "repository, icon, host, port, identifierField, logIndex...). identifierField and "
                + "logIndex are read when building links.")
        Map<String, Object> metadata,
        @Schema(description = "Optional. The environments the system is deployed in. Empty means the same as its "
                + "platform. It may only narrow the platform's list; a system with a longer list is "
                + "rejected.",
                example = "[1, 2]")
        List<Long> environmentIds,
        @Schema(description = "Optional. Tools that never apply to this system, even when bound on its platform or "
                + "as the product default (for example a logging tool for a database).",
                example = "[3]")
        List<Long> excludedToolIds) {

    public SystemRequest(String name, String description, Long platformId, String type,
                         List<AttributeEntry> attributes, List<Dashboard> dashboards,
                         Map<String, Object> metadata) {
        this(name, description, platformId, type, attributes, dashboards, metadata, null, null);
    }
}
