package com.flowark.api.service;

/** The prompt users copy into their own AI tool to produce a workflow import file (PR-10). */
final class PromptTemplates {

    static final String WORKFLOW_EXTRACTION = """
            You are documenting how API requests flow through a distributed system.

            Analyse the code or architecture documentation I provide below. For every distinct API path (an entry
            point such as POST /payments), produce one workflow object. Return ONLY a JSON ARRAY of workflow
            objects - no commentary, no markdown fences. Even if you find a single API path, return an array with
            one element.

            Each workflow object has exactly these fields:
            {
              "name": "Create Payment",
              "description": "What this API path does",
              "tags": ["payments", "critical"],
              "entryPoint": { "system": "Payment API", "method": "POST", "endpoint": "/payments" },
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

            Rules:
            - method is one of GET, POST, PUT, DELETE, PATCH.
            - protocol is one of http, grpc, kafka, sqs, sns, kinesis, rabbitmq, ibm_mq, activemq, database_write,
              database_read, service_mesh. mode is sync or async.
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
