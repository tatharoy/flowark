package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "The kind of item a change refers to: product, environment, tool, platform, "
        + "system or workflow.")
public enum DefinitionKind {
    PRODUCT,
    ENVIRONMENT,
    TOOL,
    PLATFORM,
    SYSTEM,
    WORKFLOW;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
