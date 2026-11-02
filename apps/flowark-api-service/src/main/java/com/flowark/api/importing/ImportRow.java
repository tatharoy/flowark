package com.flowark.api.importing;

import java.util.Map;

/** One data row of an uploaded file; {@code number} is the 1-based row in the file, header excluded. */
public record ImportRow(int number, Map<String, String> values) {

    public String get(String key) {
        return values.get(key);
    }
}
