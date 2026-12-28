package com.flowark.api.support;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The blanks of a saved prompt and of its query. In a text every blank counts; in a query only one inside a quoted
 * string does, because braces outside quotes are Dynatrace syntax ({@code by:{system}}). Values are filled in as escaped
 * text, so what a person types can never become part of the query.
 */
public final class QueryBlanks {

    /** Every blank there is. */
    public static final Set<String> NAMES = Set.of("workflow", "system", "system2", "system3", "id", "correlationId");

    private static final Pattern IN_BRACES = Pattern.compile("\\{([^{}]*)\\}");
    private static final Pattern BLANK = Pattern.compile("\\{(workflow|system3|system2|system|correlationId|id)\\}");

    private QueryBlanks() {
    }

    /** The characters of one string literal of a query, between its quotes. */
    private record Literal(int from, int to, boolean raw) {
    }

    /** The blanks of a text, in the order they first appear. */
    public static Set<String> inText(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = BLANK.matcher(text);
        while (m.find()) {
            found.add(m.group(1));
        }
        return found;
    }

    /** Words in braces that are not blanks: most likely a typing mistake. */
    public static Set<String> unknownInText(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = IN_BRACES.matcher(text);
        while (m.find()) {
            if (!NAMES.contains(m.group(1))) {
                found.add(m.group(1));
            }
        }
        return found;
    }

    /** The blanks inside the quoted strings of a query. */
    public static Set<String> inQuery(String query) {
        Set<String> found = new LinkedHashSet<>();
        for (Literal literal : literals(query)) {
            found.addAll(inText(query.substring(literal.from(), literal.to())));
        }
        return found;
    }

    /** True when a blank is in a triple-quoted string, where a value cannot be escaped. */
    public static boolean inRawString(String query) {
        return literals(query).stream().anyMatch(l -> l.raw() && !inText(query.substring(l.from(), l.to())).isEmpty());
    }

    /**
     * The query with each quoted blank replaced by its escaped value; a blank without a value stays. Each place is filled
     * once, so a value that looks like a blank is not filled again.
     */
    public static String fill(String query, Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        int done = 0;
        for (Literal literal : literals(query)) {
            Matcher m = BLANK.matcher(query).region(literal.from(), literal.to());
            while (m.find()) {
                String value = values.get(m.group(1));
                if (value == null) {
                    continue;
                }
                if (literal.raw()) {
                    throw new IllegalStateException("A blank in a raw string cannot be filled");
                }
                out.append(query, done, m.start()).append(escape(value));
                done = m.end();
            }
        }
        return out.append(query, done, query.length()).toString();
    }

    /** True when the query starts with {@code fetch} or {@code timeseries}, after any comments. */
    public static boolean readsOnly(String query) {
        int i = 0;
        while (i < query.length()) {
            int comment = commentEnd(query, i);
            if (comment > i) {
                i = comment;
            } else if (Character.isWhitespace(query.charAt(i))) {
                i++;
            } else {
                return startsWord(query, i, "fetch") || startsWord(query, i, "timeseries");
            }
        }
        return false;
    }

    private static boolean startsWord(String text, int at, String word) {
        int end = at + word.length();
        return text.startsWith(word, at) && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)));
    }

    /** The end of the comment starting at {@code i}, or {@code i} when none starts there. */
    private static int commentEnd(String query, int i) {
        if (query.startsWith("//", i)) {
            int end = query.indexOf('\n', i);
            return end < 0 ? query.length() : end;
        }
        if (query.startsWith("/*", i)) {
            int end = query.indexOf("*/", i + 2);
            return end < 0 ? query.length() : end + 2;
        }
        return i;
    }

    private static List<Literal> literals(String query) {
        List<Literal> found = new ArrayList<>();
        int i = 0;
        while (i < query.length()) {
            int comment = commentEnd(query, i);
            if (comment > i) {
                i = comment;
            } else if (query.startsWith("\"\"\"", i)) {
                int end = query.indexOf("\"\"\"", i + 3);
                int to = end < 0 ? query.length() : end;
                found.add(new Literal(i + 3, to, true));
                i = to + 3;
            } else if (query.charAt(i) == '"') {
                int to = i + 1;
                while (to < query.length() && query.charAt(to) != '"') {
                    to += query.charAt(to) == '\\' ? 2 : 1;
                }
                to = Math.min(to, query.length());
                found.add(new Literal(i + 1, to, false));
                i = to + 1;
            } else if (query.charAt(i) == '`') {
                int end = query.indexOf('`', i + 1);
                i = end < 0 ? query.length() : end + 1;
            } else {
                i++;
            }
        }
        return found;
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (!Character.isISOControl(c)) {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
