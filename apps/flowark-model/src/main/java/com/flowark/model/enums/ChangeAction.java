package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What applying a definition does to one item: create, update, unchanged or "
        + "delete.")
public enum ChangeAction {
    CREATE,
    UPDATE,
    UNCHANGED,
    DELETE;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
