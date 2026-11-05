package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "sync when the caller waits for the response; async when the call is "
        + "fire-and-forget (queues, topics, events).")
public enum ConnectionMode {
    SYNC,
    ASYNC;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
