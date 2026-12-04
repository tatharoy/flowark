package com.flowark.api.support;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A machine-readable reference of a dashboard, read from its URL per vendor, so the agent service can ask the tool for the
 * dashboard definition: the Dynatrace dashboard id, the Grafana uid, the Datadog dashboard id or the Splunk dashboard name.
 * Null when the URL does not carry one (the dashboard stays a link).
 */
public final class DashboardReferences {

    private static final Pattern ID_PARAMETER = Pattern.compile("(?:^|[?&;])id=([^&;#]+)");
    private static final Set<String> DATADOG_LISTS = Set.of("lists", "list", "reports", "report");
    private static final Set<String> SPLUNK_PAGES = Set.of("search", "dashboards", "dashboard", "reports", "report", "alerts",
            "datasets", "data", "pivot", "home", "launcher");

    private DashboardReferences() {
    }

    public static String ref(String vendor, String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String rest = url.trim();
        String fragment = "";
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            fragment = rest.substring(hash + 1);
            rest = rest.substring(0, hash);
        }
        String query = "";
        int question = rest.indexOf('?');
        if (question >= 0) {
            query = rest.substring(question + 1);
            rest = rest.substring(0, question);
        }
        List<String> segments = segments(rest);
        return switch (vendor == null ? "" : vendor.toLowerCase(Locale.ROOT)) {
            case "dynatrace" -> dynatrace(segments, query, fragment);
            case "grafana" -> after(segments, Set.of("d", "d-solo"), Set.of());
            case "datadog" -> after(segments, Set.of("dashboard"), DATADOG_LISTS);
            case "splunk" -> splunk(segments);
            default -> null;
        };
    }

    private static String dynatrace(List<String> segments, String query, String fragment) {
        String fromPath = after(segments, Set.of("dashboard"), Set.of());
        if (fromPath != null) {
            return fromPath;
        }
        for (String source : List.of(query, fragment)) {
            Matcher m = ID_PARAMETER.matcher(source);
            if (m.find()) {
                return decode(m.group(1));
            }
        }
        return null;
    }

    private static String splunk(List<String> segments) {
        String named = after(segments, Set.of("dashboards"), SPLUNK_PAGES);
        if (named != null) {
            return named;
        }
        int app = segments.indexOf("app");
        if (app >= 0 && segments.size() > app + 2) {
            String name = segments.get(app + 2);
            return SPLUNK_PAGES.contains(name.toLowerCase(Locale.ROOT)) ? null : name;
        }
        return null;
    }

    /** The segment after the first marker segment, unless it is empty or one of the excluded words. */
    private static String after(List<String> segments, Set<String> markers, Set<String> excluded) {
        for (int i = 0; i < segments.size() - 1; i++) {
            if (markers.contains(segments.get(i))) {
                String next = segments.get(i + 1);
                return excluded.contains(next.toLowerCase(Locale.ROOT)) ? null : next;
            }
        }
        return null;
    }

    private static List<String> segments(String withoutQuery) {
        String path = withoutQuery;
        int scheme = path.indexOf("://");
        if (scheme >= 0) {
            int slash = path.indexOf('/', scheme + 3);
            path = slash < 0 ? "" : path.substring(slash);
        }
        List<String> result = new ArrayList<>();
        for (String part : path.split("/")) {
            if (!part.isBlank()) {
                result.add(decode(part));
            }
        }
        return result;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return text;
        }
    }
}
