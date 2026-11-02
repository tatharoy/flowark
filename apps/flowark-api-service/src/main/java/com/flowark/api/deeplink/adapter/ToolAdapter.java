package com.flowark.api.deeplink.adapter;

import com.flowark.model.enums.ToolVendor;

/** Knows the search URL convention of one tool vendor. New vendors only need a new adapter bean. */
public interface ToolAdapter {

    ToolVendor vendor();

    /** Default search template using {@code {{variable}}} tokens, or null when the vendor has none. */
    String defaultSearchTemplate();
}
