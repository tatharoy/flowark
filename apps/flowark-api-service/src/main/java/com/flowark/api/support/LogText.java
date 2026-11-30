package com.flowark.api.support;

/**
 * Makes free text safe to put in a log line: control characters (line breaks) are replaced so a request cannot forge
 * log lines, and the text is cut to a readable length. Use it for every name, message or other text that came from a
 * request. Ids, counts and enum values need no cleaning.
 */
public final class LogText {

    /** Longest text written to a log line; the rest is replaced by an ellipsis. */
    public static final int MAX_LENGTH = 200;

    private LogText() {
    }

    /** The text on one line, at most {@value #MAX_LENGTH} characters; {@code null} becomes an empty string. */
    public static String safe(String text) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("[\\p{Cntrl}]", " ");
        return oneLine.length() <= MAX_LENGTH ? oneLine : oneLine.substring(0, MAX_LENGTH) + "...";
    }
}
