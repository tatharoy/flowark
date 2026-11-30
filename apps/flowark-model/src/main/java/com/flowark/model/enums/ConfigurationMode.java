package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "How a definition is applied: merge creates and updates what the document lists "
        + "and leaves everything else alone; sync also deletes what the document does not "
        + "list (needs prune=true).")
public enum ConfigurationMode {
    MERGE,
    SYNC;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
