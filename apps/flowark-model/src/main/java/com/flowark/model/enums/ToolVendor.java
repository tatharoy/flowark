package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Which vendor adapter builds the search deep links: splunk, datadog, elk, "
        + "dynatrace, grafana, cloudwatch, or custom (needs a searchUrlTemplate).")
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
