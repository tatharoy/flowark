package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "The relational database a data export is written for. The statements follow its syntax: "
        + "quoting, types, auto-increment ids, how long text is written and how id counters are reset. `mysql` also "
        + "covers MariaDB, Amazon Aurora MySQL and Percona Server.")
public enum ExportTarget {
    POSTGRESQL,
    MYSQL,
    ORACLE;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Reads the lowercase wire value; {@code null} for text that is not a target. */
    @JsonCreator
    public static ExportTarget fromValue(String text) {
        if (text == null) {
            return null;
        }
        for (ExportTarget target : values()) {
            if (target.value().equalsIgnoreCase(text.trim())) {
                return target;
            }
        }
        return null;
    }

    /** Parses a request value, naming the accepted ones when it is not valid. */
    public static ExportTarget parse(String text) {
        ExportTarget target = fromValue(text);
        if (target == null) {
            throw new IllegalArgumentException("target must be 'postgresql', 'mysql' or 'oracle', not '" + text + "'");
        }
        return target;
    }
}
