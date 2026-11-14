package com.flowark.model.enums;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

@Schema(description = "How two systems talk to each other. APIs: http, grpc, soap, graphql, websocket, service_mesh. "
        + "Messaging: kafka, sqs, sns, kinesis, rabbitmq, ibm_mq, activemq, jms, service_bus, event_hubs, pubsub, "
        + "eventbridge, event_grid, nats, pulsar, mqtt. Data: database_read, database_write, cache_read, cache_write. "
        + "Storage and files: object_storage_read, object_storage_write, file_read, file_write. Other: smtp, other.",
        example = "http")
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
    SERVICE_MESH,
    SOAP,
    GRAPHQL,
    WEBSOCKET,
    JMS,
    SERVICE_BUS,
    EVENT_HUBS,
    PUBSUB,
    EVENTBRIDGE,
    EVENT_GRID,
    NATS,
    PULSAR,
    MQTT,
    CACHE_READ,
    CACHE_WRITE,
    OBJECT_STORAGE_READ,
    OBJECT_STORAGE_WRITE,
    FILE_READ,
    FILE_WRITE,
    SMTP,
    OTHER;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
