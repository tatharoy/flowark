package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What a monitoring tool is mainly used for: logging, apm, metrics, tracing or "
        + "other (anything that does not fit, for example a message broker console).")
public enum ToolCategory {
    LOGGING,
    APM,
    METRICS,
    TRACING,
    OTHER;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
