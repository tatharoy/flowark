package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Default investigation mode of a product: links_only (deep links only, Flowark reads nothing), "
        + "ai_assisted (Flowark also reads the product's log and APM tools itself, read-only, and answers questions in "
        + "plain words with an AI model; unlocks Ask and the tool connectors) or ai_assisted_rca (adds root-cause "
        + "suggestions; stored, not available yet).")
public enum InvestigationMode {
    LINKS_ONLY,
    AI_ASSISTED,
    AI_ASSISTED_RCA;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
