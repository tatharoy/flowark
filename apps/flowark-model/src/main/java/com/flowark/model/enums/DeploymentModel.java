package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "How a platform is deployed: cloud, saas, on-prem or other.")
public enum DeploymentModel {
    CLOUD("cloud"),
    SAAS("saas"),
    ON_PREM("on-prem"),
    OTHER("other");

    private final String value;

    DeploymentModel(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }
}
