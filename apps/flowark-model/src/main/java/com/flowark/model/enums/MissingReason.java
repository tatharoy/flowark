package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Why a link could not be built: no_tool, no_address_in_environment, needs_attributes, "
        + "identifier_required, kind_not_supported, not_deployed, external_system, "
        + "logs_from_caller, unresolved_placeholder or no_template.")
public enum MissingReason {
    NO_TOOL,
    NO_ADDRESS_IN_ENVIRONMENT,
    NEEDS_ATTRIBUTES,
    IDENTIFIER_REQUIRED,
    KIND_NOT_SUPPORTED,
    NOT_DEPLOYED,
    EXTERNAL_SYSTEM,
    LOGS_FROM_CALLER,
    UNRESOLVED_PLACEHOLDER,
    NO_TEMPLATE;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
