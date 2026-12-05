package com.flowark.linking;

import com.flowark.model.enums.MissingReason;
import java.util.List;

/**
 * A link, or the reason there is none. Never a guess.
 *
 * @param url        the link; null when missing
 * @param query      the query text, to show and copy; null for links without a query
 * @param filters    the field clauses alone (without identifier or error clause), or null
 * @param used       the fields that entered the query (empty when the URL pattern carries no query)
 * @param unresolved placeholders of the pattern that had no value; they stay literal in the URL
 * @param missing    why there is no link; null when there is one
 * @param detail     explanation of the missing reason
 * @param warnings   things to tell the user about a link that was built, for example that the identifier is searched as free text
 */
public record Built(String url, String query, String filters, List<ResolvedField> used, List<String> unresolved,
                    MissingReason missing, String detail, List<String> warnings) {

    public Built(String url, String query, String filters, List<ResolvedField> used, List<String> unresolved,
                 MissingReason missing, String detail) {
        this(url, query, filters, used, unresolved, missing, detail, List.of());
    }

    public static Built missing(MissingReason reason, String detail) {
        return new Built(null, null, null, List.of(), List.of(), reason, detail);
    }

    public boolean isMissing() {
        return missing != null;
    }
}
