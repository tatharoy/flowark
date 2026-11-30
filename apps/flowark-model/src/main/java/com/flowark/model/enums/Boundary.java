package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Whether a system belongs to this product (internal) or is third-party / out of "
        + "scope (external). External systems are terminal: Flowark has no visibility into "
        + "their downstream calls.")
public enum Boundary {
    INTERNAL,
    EXTERNAL;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
