package com.flowark.linking;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** How a vendor writes a time in its URL. */
public enum TimeStyle {
    EPOCH_SECONDS,
    EPOCH_MILLIS,
    ISO8601;

    public String format(Instant instant) {
        return switch (this) {
            case EPOCH_SECONDS -> String.valueOf(instant.getEpochSecond());
            case EPOCH_MILLIS -> String.valueOf(instant.toEpochMilli());
            case ISO8601 -> instant.truncatedTo(ChronoUnit.SECONDS).toString();
        };
    }

    public static TimeStyle parse(String text) {
        if (text == null || text.isBlank()) {
            return ISO8601;
        }
        return valueOf(text.trim().toUpperCase(Locale.ROOT));
    }
}
