package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum ToolVendor {
    SPLUNK,
    DATADOG,
    ELK,
    DYNATRACE,
    GRAFANA,
    CLOUDWATCH,
    CUSTOM;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
