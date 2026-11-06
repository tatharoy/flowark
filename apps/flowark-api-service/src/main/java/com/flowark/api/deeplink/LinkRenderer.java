package com.flowark.api.deeplink;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders {@code {{variable}}} URL templates. Values are percent-encoded, except {@code base_url} which is
 * inserted as configured (minus a trailing slash). Unknown variables stay literal and are reported.
 */
public final class LinkRenderer {

    public static final String BASE_URL = "base_url";

    private static final Pattern VARIABLE = Pattern.compile("\\{\\{([a-zA-Z0-9_.-]+)}}");

    private LinkRenderer() {
    }

    public record Rendered(String url, List<String> unresolved) {
    }

    public static Rendered render(String template, Map<String, String> variables) {
        Set<String> unresolved = new LinkedHashSet<>();
        Matcher matcher = VARIABLE.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = variables.get(key);
            String replacement;
            if (value == null) {
                unresolved.add(key);
                replacement = matcher.group();
            } else if (BASE_URL.equals(key)) {
                replacement = stripTrailingSlash(value);
            } else {
                replacement = encode(value);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return new Rendered(out.toString(), List.copyOf(unresolved));
    }

    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String stripTrailingSlash(String url) {
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
