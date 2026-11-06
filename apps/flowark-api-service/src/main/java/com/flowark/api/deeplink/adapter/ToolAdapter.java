package com.flowark.api.deeplink.adapter;

/** Knows the search URL convention of one tool vendor. New vendors only need a new adapter bean. */
public interface ToolAdapter {

    /** Lowercase vendor key, for example {@code splunk}. */
    String vendor();

    /** Default search template using {@code {{variable}}} tokens, or null when the vendor has none. */
    String defaultSearchTemplate();

    /** One attribute field as a search clause in the vendor's query syntax. */
    default String clause(String field, String value) {
        return field + "=\"" + value.replace("\"", "\\\"") + "\"";
    }

    /** Text placed between clauses (and before the first one when it is appended to an existing query). */
    default String separator() {
        return " ";
    }
}
