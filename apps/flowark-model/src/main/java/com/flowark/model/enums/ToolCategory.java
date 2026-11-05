package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What a monitoring tool is mainly used for: logging, apm, metrics or tracing.")
public enum ToolCategory {
    LOGGING,
    APM,
    METRICS,
    TRACING;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
