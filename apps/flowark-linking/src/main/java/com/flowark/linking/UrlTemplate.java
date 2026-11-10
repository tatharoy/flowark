package com.flowark.linking;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills {@code {{placeholder}}} URL patterns. Values are encoded as the dialect says, except {@code base_url}, which is
 * inserted as configured (minus a trailing slash). Unknown placeholders stay literal and are reported.
 */
public final class UrlTemplate {

    public static final String BASE_URL = "base_url";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-zA-Z0-9_.-]+)}}");

    private UrlTemplate() {
    }

    /** The URL and the placeholders that had no value. */
    public record Filled(String url, List<String> unresolved) {
    }

    public static Filled fill(String pattern, Map<String, String> values, UrlEncoding encoding) {
        Set<String> unresolved = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(pattern);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = values.get(key);
            String replacement;
            if (value == null) {
                unresolved.add(key);
                replacement = matcher.group();
            } else if (BASE_URL.equals(key)) {
                replacement = stripTrailingSlash(value);
            } else {
                replacement = encoding.encode(value);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return new Filled(out.toString(), List.copyOf(unresolved));
    }

    /** The placeholder names a pattern uses, for validation. */
    public static Set<String> placeholders(String pattern) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(pattern);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private static String stripTrailingSlash(String url) {
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
