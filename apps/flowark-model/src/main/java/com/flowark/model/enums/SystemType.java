package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Kind of system in the inventory. Wire values are lowercase: microservice, "
        + "database, message_broker, lambda, api_gateway, load_balancer, "
        + "integration_platform, cache, external_api, service_mesh.")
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
