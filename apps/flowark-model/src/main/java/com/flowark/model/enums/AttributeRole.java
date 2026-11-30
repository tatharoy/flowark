package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "What an attribute field means: correlation_id, object_id, environment_tag, cluster, "
        + "namespace, region, account, application, index, data_view, logger, stream, "
        + "log_group, level, message, timestamp, service or other. Roles drive which field "
        + "carries the identifier, the vendor field names and the Errors only clause.")
public enum AttributeRole {
    CORRELATION_ID,
    OBJECT_ID,
    ENVIRONMENT_TAG,
    CLUSTER,
    NAMESPACE,
    REGION,
    ACCOUNT,
    APPLICATION,
    INDEX,
    DATA_VIEW,
    LOGGER,
    STREAM,
    LOG_GROUP,
    LEVEL,
    MESSAGE,
    TIMESTAMP,
    SERVICE,
    OTHER;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
