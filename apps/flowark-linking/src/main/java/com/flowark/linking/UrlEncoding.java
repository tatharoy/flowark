package com.flowark.linking;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** How placeholder values are written into a URL. A new tool that needs another encoding adds one value here. */
public enum UrlEncoding {
    /** Percent-encoding for a query string (space as %20). */
    QUERY,
    /** Values are inserted as they are. */
    NONE,
    /** Kibana keeps its state as rison in the URL: strings are single-quoted with ! escapes, then percent-encoded. */
    RISON,
    /** The AWS console writes % as * in its URL state. */
    AWS_CONSOLE,
    /** The value sits inside a JSON string that is part of the URL (Grafana Explore): JSON escapes, then percent-encoding. */
    JSON;

    public String encode(String value) {
        return switch (this) {
            case NONE -> value;
            case QUERY -> percent(value);
            case RISON -> rison(value);
            case AWS_CONSOLE -> percent(value).replace("%", "*");
            case JSON -> percent(jsonString(value));
        };
    }

    public static UrlEncoding parse(String text) {
        if (text == null || text.isBlank()) {
            return QUERY;
        }
        return valueOf(text.trim().toUpperCase(Locale.ROOT));
    }

    private static String percent(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String jsonString(String value) {
        StringBuilder out = new StringBuilder();
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static String rison(String value) {
        String quoted = "'" + value.replace("!", "!!").replace("'", "!'") + "'";
        return percent(quoted).replace("%27", "'").replace("%21", "!").replace("%3A", ":").replace("%28", "(")
                .replace("%29", ")").replace("%2C", ",");
    }
}
