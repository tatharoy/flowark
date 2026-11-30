package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "The kind of link Flowark builds into a tool: log_search (a log search), service (the "
        + "service health page), trace (a trace search) or problems (the problems or alerts "
        + "page).")
public enum LinkKind {
    LOG_SEARCH,
    SERVICE,
    TRACE,
    PROBLEMS;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
