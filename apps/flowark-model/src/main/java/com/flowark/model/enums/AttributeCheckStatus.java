package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What running a system's own log search in its tool showed: found (the search returned "
        + "records, so the attributes point at real logs), none (the search ran and returned nothing in the window), "
        + "failed (the tool refused or could not run the search) or not_checked (Flowark did not run it; the message "
        + "says why).")
public enum AttributeCheckStatus {
    FOUND,
    NONE,
    FAILED,
    NOT_CHECKED;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
