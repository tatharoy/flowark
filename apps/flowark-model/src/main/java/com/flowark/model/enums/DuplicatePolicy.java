package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What an import does with rows that already exist: skip leaves them untouched, "
        + "update overwrites them.")
public enum DuplicatePolicy {
    SKIP,
    UPDATE;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
