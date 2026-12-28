package com.flowark.api.support;

import java.util.List;
import java.util.regex.Pattern;

/** Recognises the start of the tokens and keys people paste by mistake, so they are never stored or sent on. */
public final class TokenScan {

    /** What the common tokens start with. */
    public static final List<String> PREFIXES = List.of("dt0s16.", "dt0c01.", "sk-", "xox", "ghp_", "AKIA");

    /** A prefix at the start of a word, followed by enough token characters not to be an ordinary word. */
    private static final Pattern ANYWHERE = Pattern.compile(
            "(?<![A-Za-z0-9_-])(?:dt0[sc]\\d{2}\\.|sk-|xox[a-z]-|ghp_|AKIA)[A-Za-z0-9._-]{8}");

    private TokenScan() {
    }

    /** True when the text holds, anywhere in it, something that looks like a token. */
    public static boolean looksLikeToken(String text) {
        return text != null && ANYWHERE.matcher(text).find();
    }
}
