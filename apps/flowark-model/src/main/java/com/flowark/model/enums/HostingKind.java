package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Where a tool runs: saas (the vendor hosts it, for example Dynatrace SaaS or Splunk Cloud) or "
        + "self_hosted (the organization runs it, for example Dynatrace Managed or Splunk Enterprise).")
public enum HostingKind {
    SAAS,
    SELF_HOSTED;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
