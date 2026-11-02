package com.flowark.api.support;

import java.util.regex.Pattern;

/** Strips HTML tags and control characters from free text before it is stored. */
public final class TextSanitizer {

    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\r\\n\\t]]");

    private TextSanitizer() {
    }

    public static String clean(String value) {
        if (value == null) {
            return null;
        }
        String withoutTags = TAGS.matcher(value).replaceAll("");
        String withoutControl = CONTROL.matcher(withoutTags).replaceAll("");
        String trimmed = withoutControl.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
