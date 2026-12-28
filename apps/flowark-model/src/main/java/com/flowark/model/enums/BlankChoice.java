package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;

/** What one value of a pasted query becomes when a saved prompt is asked. */
@Schema(description = "What a value found in a pasted query becomes: system (a blank that takes a system), id or "
        + "correlationId (a blank that takes an id) or fixed (the value stays in the query).")
public enum BlankChoice {
    SYSTEM("system"), ID("id"), CORRELATION_ID("correlationId"), FIXED("fixed");

    private final String value;

    BlankChoice(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }
}
