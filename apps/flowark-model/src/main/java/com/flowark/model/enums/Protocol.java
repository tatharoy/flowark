package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum Protocol {
    HTTP,
    GRPC,
    KAFKA,
    SQS,
    SNS,
    KINESIS,
    RABBITMQ,
    IBM_MQ,
    ACTIVEMQ,
    DATABASE_WRITE,
    DATABASE_READ,
    SERVICE_MESH;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
