package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Default investigation mode of a product: links_only (deep links only) or "
        + "ai_assisted (stored for the later AI layer; it behaves like links_only today).")
public enum InvestigationMode {
    LINKS_ONLY,
    AI_ASSISTED;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
