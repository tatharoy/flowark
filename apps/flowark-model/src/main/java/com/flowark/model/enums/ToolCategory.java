package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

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
