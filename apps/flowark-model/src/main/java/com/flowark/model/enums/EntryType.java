package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

/** How a workflow is started; the entry point's endpoint is read according to it. */
@Schema(description = "How a workflow starts, and so what the entry point's endpoint holds: http (a path; the only "
        + "type with a method), grpc (Service/Method), soap (operation), graphql (query or mutation name), websocket "
        + "(path or channel), message (topic or queue consumed), schedule (cron expression or schedule name), event "
        + "(event source and name, for example s3:ObjectCreated), file (path or pattern of the files picked up), "
        + "database_trigger (table or change stream) or manual (job or command name).", example = "http")
public enum EntryType {
    HTTP,
    GRPC,
    SOAP,
    GRAPHQL,
    WEBSOCKET,
    MESSAGE,
    SCHEDULE,
    EVENT,
    FILE,
    DATABASE_TRIGGER,
    MANUAL;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
