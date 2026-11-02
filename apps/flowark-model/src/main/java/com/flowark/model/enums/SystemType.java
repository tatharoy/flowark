package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum SystemType {
    MICROSERVICE,
    DATABASE,
    MESSAGE_BROKER,
    LAMBDA,
    API_GATEWAY,
    LOAD_BALANCER,
    INTEGRATION_PLATFORM,
    CACHE,
    EXTERNAL_API,
    SERVICE_MESH;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
