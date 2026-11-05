package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "How two systems talk to each other: http, grpc, kafka, sqs, sns, kinesis, "
        + "rabbitmq, ibm_mq, activemq, database_write, database_read or service_mesh.")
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
