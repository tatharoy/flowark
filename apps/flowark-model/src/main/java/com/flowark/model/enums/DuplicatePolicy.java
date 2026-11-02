package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum DuplicatePolicy {
    SKIP,
    UPDATE;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
