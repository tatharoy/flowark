package com.flowark.api.support;

import java.util.Collection;
import java.util.Locale;
import java.util.Optional;

/** "Did you mean" support for unknown names: the closest known name when it is close enough to be a typo. */
public final class Suggestions {

    public static final String MARKER = " Did you mean '";

    private Suggestions() {
    }

    /** The known name closest to {@code name}, if at most about a third of its characters differ. */
    public static Optional<String> closest(String name, Collection<String> known) {
        if (name == null || known == null) {
            return Optional.empty();
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String candidate : known) {
            int distance = distance(wanted, candidate.toLowerCase(Locale.ROOT));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        int allowed = Math.max(2, wanted.length() / 3);
        return best != null && bestDistance <= allowed ? Optional.of(best) : Optional.empty();
    }

    /** The text appended to a message, or an empty string when there is no suggestion. */
    public static String hint(String name, Collection<String> known) {
        return closest(name, known).map(c -> MARKER + c + "'?").orElse("");
    }

    static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }
}
