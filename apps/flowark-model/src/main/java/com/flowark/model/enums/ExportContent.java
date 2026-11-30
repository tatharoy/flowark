package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What a data export script contains. `data` inserts the rows into tables that already exist "
        + "(start Flowark once on the empty target database and it creates them). `full` also creates the tables and "
        + "records Flowark's migration history, so a completely empty database works and Flowark does not migrate it "
        + "again.")
public enum ExportContent {
    DATA,
    FULL;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Reads the lowercase wire value; {@code null} for text that is not a content kind. */
    @JsonCreator
    public static ExportContent fromValue(String text) {
        if (text == null) {
            return null;
        }
        for (ExportContent content : values()) {
            if (content.value().equalsIgnoreCase(text.trim())) {
                return content;
            }
        }
        return null;
    }

    /** Parses a request value, naming the accepted ones when it is not valid. */
    public static ExportContent parse(String text) {
        ExportContent content = fromValue(text);
        if (content == null) {
            throw new IllegalArgumentException("content must be 'data' or 'full', not '" + text + "'");
        }
        return content;
    }
}
