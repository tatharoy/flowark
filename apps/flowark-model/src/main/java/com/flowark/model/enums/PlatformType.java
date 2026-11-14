package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What kind of platform systems run on: a kind of runtime, data service or SaaS, not a vendor product (the vendor
 * product goes in the platform's name, its provider, or {@code metadata.technology}).
 *
 * <p>Version 1 used vendor values ({@code aks}, {@code eks}, {@code lambda}...). They are still accepted on input and
 * mapped by {@link #LEGACY}; they are never written.
 */
@Schema(description = "What kind of platform it is. Compute: kubernetes, serverless, container_service, app_platform, "
        + "application_server, virtual_machine, bare_metal, mainframe, static_hosting. Integration: integration, "
        + "api_gateway, workflow_orchestration. Messaging: event_streaming, message_queue, event_bus. Data: "
        + "relational_database, document_database, key_value_database, cache, search, data_warehouse, data_processing, "
        + "graph_database. Storage: object_storage, file_storage. AI: ai_service. SaaS by purpose: crm, erp, payments, "
        + "identity, communications, itsm, external_api. Or other. The old values aks, eks, gke, lambda, function, ecs, "
        + "linux, weblogic, tomcat and kafka are still accepted and mapped.", example = "kubernetes")
public enum PlatformType {
    KUBERNETES,
    SERVERLESS,
    CONTAINER_SERVICE,
    APP_PLATFORM,
    APPLICATION_SERVER,
    VIRTUAL_MACHINE,
    BARE_METAL,
    MAINFRAME,
    STATIC_HOSTING,
    INTEGRATION,
    API_GATEWAY,
    WORKFLOW_ORCHESTRATION,
    EVENT_STREAMING,
    MESSAGE_QUEUE,
    EVENT_BUS,
    RELATIONAL_DATABASE,
    DOCUMENT_DATABASE,
    KEY_VALUE_DATABASE,
    CACHE,
    SEARCH,
    DATA_WAREHOUSE,
    DATA_PROCESSING,
    GRAPH_DATABASE,
    OBJECT_STORAGE,
    FILE_STORAGE,
    AI_SERVICE,
    CRM,
    ERP,
    PAYMENTS,
    IDENTITY,
    COMMUNICATIONS,
    ITSM,
    EXTERNAL_API,
    OTHER;

    /** Version 1 values and the type each one now means. */
    public static final Map<String, PlatformType> LEGACY = Map.of(
            "aks", KUBERNETES, "eks", KUBERNETES, "gke", KUBERNETES,
            "lambda", SERVERLESS, "function", SERVERLESS,
            "ecs", CONTAINER_SERVICE,
            "linux", VIRTUAL_MACHINE,
            "weblogic", APPLICATION_SERVER, "tomcat", APPLICATION_SERVER,
            "kafka", EVENT_STREAMING);

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Reads a wire value, accepting the version 1 values; unknown values fail like any other enum. */
    @JsonCreator
    public static PlatformType fromValue(String value) {
        return find(value).orElseThrow(() -> new IllegalArgumentException("Unknown platform type: " + value));
    }

    /** The type for a current or version 1 wire value, if it is one. */
    public static Optional<PlatformType> find(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String key = value.trim().toLowerCase(Locale.ROOT);
        PlatformType legacy = LEGACY.get(key);
        if (legacy != null) {
            return Optional.of(legacy);
        }
        return Arrays.stream(values()).filter(t -> t.value().equals(key)).findFirst();
    }
}
