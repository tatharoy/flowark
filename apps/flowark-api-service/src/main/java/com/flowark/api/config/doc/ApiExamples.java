package com.flowark.api.config.doc;

/** Request examples shown in Swagger UI. They use the ids that the demo data creates for the first product. */
public final class ApiExamples {

    public static final String PRODUCT_CREATE = """
            {
              "name": "Payments Platform",
              "description": "Card payments and refunds"
            }""";

    public static final String PRODUCT_UPDATE = """
            {
              "name": "Payments Platform",
              "description": "Card payments and refunds",
              "defaultEnvironmentId": 3,
              "primaryToolId": 1
            }""";

    public static final String ENVIRONMENT = """
            {
              "name": "production",
              "label": "Production (EU)",
              "sortOrder": 3
            }""";

    public static final String TOOL_SPLUNK = """
            {
              "name": "Splunk",
              "category": "logging",
              "vendor": "splunk",
              "defaultIdentifierField": "correlationId",
              "defaultLogIndex": "main",
              "environments": [
                { "environmentId": 1, "baseUrl": "https://splunk-dev.example.com" },
                { "environmentId": 3, "baseUrl": "https://splunk.example.com" }
              ]
            }""";

    public static final String TOOL_CUSTOM = """
            {
              "name": "Internal Log Portal",
              "category": "logging",
              "vendor": "custom",
              "defaultIdentifierField": "traceId",
              "searchUrlTemplate": "{{base_url}}/search?field={{identifier_field}}&value={{correlation_id}}&from={{time_from}}&to={{time_to}}",
              "environments": [ { "environmentId": 3, "baseUrl": "https://logs.example.com" } ]
            }""";

    public static final String SYSTEM_INTERNAL = """
            {
              "name": "Payment API",
              "description": "Creates and settles card payments",
              "type": "microservice",
              "framework": "Spring Boot",
              "platform": "EKS",
              "team": "Payments",
              "toolId": 1,
              "logIndex": "payments",
              "identifierField": "orderId",
              "repositoryUrl": "https://git.example.com/payments/payment-api",
              "environmentIds": [1, 2, 3]
            }""";

    public static final String SYSTEM_EXTERNAL = """
            {
              "name": "Stripe API",
              "type": "external_api",
              "boundary": "external",
              "externalInfo": {
                "ownerTeam": "Stripe Support",
                "pointOfContact": "support@stripe.example.com",
                "escalationChannel": "#vendor-stripe",
                "vendorName": "Stripe"
              },
              "environmentIds": [2, 3]
            }""";

    public static final String WORKFLOW_CREATE = """
            {
              "name": "Create Payment",
              "description": "Customer payment from gateway to settlement",
              "entryPoint": { "systemId": 2, "method": "POST", "endpoint": "/api/v1/payments" },
              "favorite": true,
              "tags": ["payments", "critical"],
              "systemIds": [2, 3, 4],
              "connections": [
                {
                  "fromSystemId": 2,
                  "toSystemId": 3,
                  "protocol": "http",
                  "mode": "sync",
                  "label": "POST /payments",
                  "request": { "identifierField": "orderId", "fields": ["amount", "currency"] },
                  "response": { "successCodes": [201], "errorCodes": [400, 500], "responseFields": ["paymentId"] },
                  "correlationMapping": { "upstreamField": "orderId", "downstreamField": "orderId" }
                },
                {
                  "fromSystemId": 3,
                  "toSystemId": 4,
                  "protocol": "database_write",
                  "mode": "sync",
                  "label": "INSERT payment"
                }
              ]
            }""";

    public static final String WORKFLOW_IMPORT = """
            {
              "content": "[{\\"name\\":\\"Create Payment\\",\\
            \\"entryPoint\\":{\\"system\\":\\"API Gateway\\",\\"method\\":\\"POST\\",\\
            \\"endpoint\\":\\"/api/v1/payments\\"},\\"systems\\":[\\"API Gateway\\",\\"Payment API\\"],\\
            \\"connections\\":[{\\"from\\":\\"API Gateway\\",\\"to\\":\\"Payment API\\",\\
            \\"protocol\\":\\"http\\",\\"mode\\":\\"sync\\"}]}]",
              "selectedIndexes": [0]
            }""";

    public static final String DASHBOARD_LINK = """
            {
              "systemId": 3,
              "environmentId": 3,
              "workflowId": 1,
              "name": "Latency and errors",
              "url": "https://grafana.example.com/d/pay-latency",
              "description": "p50, p95 and p99 plus error rate",
              "sortOrder": 1
            }""";

    public static final String INVESTIGATION_A = """
            {
              "identifier": "ord-2026-7f3a",
              "workflowId": 1,
              "environmentId": 3,
              "timeFrom": "2026-11-05T09:00:00Z",
              "timeTo": "2026-11-05T10:00:00Z"
            }""";

    public static final String INVESTIGATION_B = """
            {
              "identifier": "ord-2026-7f3a",
              "environmentId": 3
            }""";

    public static final String INVESTIGATION_C = """
            {
              "workflowId": 1,
              "environmentId": 3
            }""";

    public static final String SETUP_STEP = """
            {
              "step": 4,
              "data": {
                "productName": "Payments Platform",
                "defaultMode": "links_only",
                "tools": [ { "name": "Splunk", "vendor": "splunk", "baseUrl": "https://splunk.example.com" } ],
                "logSchema": [ { "toolName": "Splunk", "identifierField": "correlationId", "logIndex": "main" } ]
              }
            }""";

    private ApiExamples() {
    }
}
