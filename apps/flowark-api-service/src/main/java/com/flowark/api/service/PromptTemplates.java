package com.flowark.api.service;

/** The prompt users copy into their own AI tool to produce a workflow import file (PR-10). */
final class PromptTemplates {

    static final String WORKFLOW_EXTRACTION = """
            You are documenting how requests and jobs flow through a distributed system.

            Analyse the code or architecture documentation I provide below. For every distinct entry point (an API
            path such as POST /payments, a consumed topic or queue, a schedule, an event, a file drop...) produce one
            workflow object. Keep only calls that leave a system (databases, caches, message brokers, storage, other
            services); ignore calls between functions inside one system. Return ONLY a JSON ARRAY of workflow
            objects - no commentary, no markdown fences. Even if you find a single entry point, return an array with
            one element.

            Each workflow object has exactly these fields:
            {
              "name": "Create Payment",
              "description": "What this flow does",
              "tags": ["payments", "critical"],
              "entryPoint": { "system": "Payment API", "type": "http", "method": "POST", "endpoint": "/payments" },
              "systems": ["Payment API", "Fraud Service", "Payments DB"],
              "connections": [
                {
                  "from": "Payment API",
                  "to": "Fraud Service",
                  "protocol": "http",
                  "mode": "sync",
                  "label": "POST /fraud/check",
                  "request": { "identifierField": "orderId", "fields": ["amount", "currency"] },
                  "response": {
                    "successCodes": [200],
                    "errorCodes": [400, 500],
                    "responseFields": ["decision"]
                  },
                  "correlationMapping": { "upstreamField": "orderId", "downstreamField": "paymentRef" }
                }
              ]
            }

            A flow that does not start with an HTTP call has no method, for example:
              "entryPoint": { "system": "Settlement Job", "type": "schedule", "endpoint": "0 2 * * *" }
              "entryPoint": { "system": "Shipping Worker", "type": "message", "endpoint": "orders.created" }

            Rules:
            - entryPoint.type is one of http, grpc, soap, graphql, websocket, message, schedule, event, file,
              database_trigger, manual (default http). endpoint holds the path, Service/Method, operation, topic or
              queue, cron expression, event name, file pattern, table or job name accordingly.
            - method (GET, POST, PUT, DELETE, PATCH) is given only for http entry points.
            - protocol is one of http, grpc, soap, graphql, websocket, service_mesh, kafka, sqs, sns, kinesis,
              rabbitmq, ibm_mq, activemq, jms, service_bus, event_hubs, pubsub, eventbridge, event_grid, nats,
              pulsar, mqtt, database_read, database_write, cache_read, cache_write, object_storage_read,
              object_storage_write, file_read, file_write, smtp, other. mode is sync or async.
            - The label says what is used: the path called, the table, the topic or queue, the bucket or file path.
            - Use the same system name everywhere; every name in entryPoint and connections must also appear in
              "systems".
            - request.identifierField is the field that identifies the transaction in that call.
            - correlationMapping shows how the identifier is renamed between systems; omit it when the identifier
              does not change or is unknown.
            - Use camelCase for every field name exactly as shown. Do not invent systems or connections you
              cannot see evidence for.
            """;

    private PromptTemplates() {
    }
}
