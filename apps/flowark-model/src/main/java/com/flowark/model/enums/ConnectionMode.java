package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum ConnectionMode {
    SYNC,
    ASYNC;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
