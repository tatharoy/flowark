package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "Runtime technology of a platform: aks, eks, gke, lambda, function, ecs, linux, "
        + "weblogic, tomcat, kafka or other.")
public enum PlatformType {
    AKS,
    EKS,
    GKE,
    LAMBDA,
    FUNCTION,
    ECS,
    LINUX,
    WEBLOGIC,
    TOMCAT,
    KAFKA,
    OTHER;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
