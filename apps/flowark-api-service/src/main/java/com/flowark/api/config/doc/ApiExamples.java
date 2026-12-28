package com.flowark.api.config.doc;

/** Request examples shown in Swagger UI. They use the ids that the demo data creates for the first product. */
public final class ApiExamples {

    public static final String PRODUCT_CREATE = """
            {
              "name": "Payments Platform",
              "description": "Card payments and refunds",
              "organizationId": 1
            }""";

    public static final String PROMPT_CREATE = """
            {
              "name": "Most common errors",
              "text": "What are the most common errors of {system}?",
              "favorite": true
            }""";

    public static final String PROMPT_FROM_QUERY = """
            {
              "name": "Errors by type",
              "text": "Which errors does {system} have most?",
              "favorite": true,
              "query": "fetch logs | filter service.name == \\"{system}\\" | summarize count(), by:{exception.type}",
              "queryTool": "dynatrace"
            }""";

    public static final String PROMPT_CONVERT = """
            {
              "tool": "dynatrace",
              "query": "fetch logs | filter service.name == \\"product-api\\" and loglevel == \\"ERROR\\""
            }""";

    public static final String PROMPT_TEST = """
            {
              "tool": "dynatrace",
              "query": "fetch logs | filter service.name == \\"{system}\\"",
              "values": {"system": "Payment API"}
            }""";

    public static final String ORGANIZATION = """
            {
              "name": "Acme Corp",
              "description": "All digital products of Acme",
              "metadata": {"owner": "platform-team"}
            }""";

    public static final String SCOPE_ITEM = """
            {
              "attributes": [
                {"type": "logging", "fields": [{"name": "index", "value": "payments"}]}
              ]
            }""";

    public static final String PRODUCT_UPDATE = """
            {
              "name": "Payments Platform",
              "description": "Card payments and refunds",
              "defaultEnvironmentId": 3,
              "defaultToolId": 1
            }""";

    public static final String ENVIRONMENT = """
            {
              "name": "production",
              "label": "Production (EU)",
              "multiRegion": true
            }""";

    public static final String TOOL_SPLUNK = """
            {
              "name": "Splunk",
              "category": "logging",
              "vendor": "splunk",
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
              "searchUrlTemplate": "{{base_url}}/search?field={{identifier_field}}&value={{correlation_id}}&from={{time_from}}&to={{time_to}}",
              "environments": [ { "environmentId": 3, "baseUrl": "https://logs.example.com" } ]
            }""";

    public static final String PLATFORM_CLOUD = """
            {
              "name": "Azure AKS cluster",
              "description": "Shared AKS cluster for payments",
              "deploymentModel": "cloud",
              "provider": "azure",
              "type": "kubernetes",
              "locations": [
                { "name": "eastus", "label": "East US", "default": true },
                { "name": "northcentralus", "label": "North Central US" }
              ],
              "environmentIds": [2, 3],
              "attributes": [
                {
                  "type": "logging",
                  "fields": [
                    { "environmentId": 3, "region": "eastus", "name": "kubernetes.cluster", "value": "aks-prod-eastus" },
                    { "environmentId": 3, "region": "northcentralus", "name": "kubernetes.cluster", "value": "aks-prod-ncus" },
                    { "environmentId": 2, "name": "kubernetes.cluster", "value": "aks-staging" }
                  ]
                }
              ],
              "dashboards": [
                { "name": "AKS cluster overview", "url": "https://dynatrace.example.com/d/aks", "toolId": 3 }
              ]
            }""";

    public static final String PLATFORM_ON_PREM = """
            {
              "name": "Frankfurt data centre",
              "deploymentModel": "on-prem",
              "type": "bare_metal",
              "locations": [ { "name": "frankfurt-dc1", "default": true } ],
              "metadata": { "owner": "infrastructure" }
            }""";

    public static final String SYSTEM_INTERNAL = """
            {
              "name": "Payment API",
              "description": "Creates and settles card payments",
              "platformId": 1,
              "type": "application",
              "attributes": [
                {
                  "toolId": 1,
                  "fields": [ { "name": "kubernetes.namespace", "value": "payments" } ]
                }
              ],
              "dashboards": [
                { "name": "Latency and errors", "url": "https://grafana.example.com/d/pay-latency", "environmentId": 3 }
              ],
              "metadata": {
                "owner": "Payments",
                "language": "Java",
                "framework": "Spring Boot",
                "repository": "https://git.example.com/payments/payment-api",
                "identifierField": "orderId",
                "logIndex": "payments"
              }
            }""";

    public static final String SYSTEM_EXTERNAL = """
            {
              "name": "Stripe API",
              "platformId": 2,
              "type": "application",
              "metadata": {
                "boundary": "external",
                "externalInfo": {
                  "ownerTeam": "Stripe Support",
                  "pointOfContact": "support@stripe.example.com",
                  "escalationChannel": "#vendor-stripe",
                  "vendorName": "Stripe"
                }
              }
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

    public static final String CONFIGURATION = """
            {
              "version": "flowark/v1",
              "product": "Payments Platform",
              "environments": [
                { "name": "dev" },
                { "name": "production", "multiRegion": true }
              ],
              "tools": [
                {
                  "name": "Splunk",
                  "vendor": "splunk",
                  "category": "logging",
                  "urls": [
                    { "environment": "dev", "baseUrl": "https://splunk-dev.example.com" },
                    { "environment": "production", "baseUrl": "https://splunk.example.com" }
                  ]
                }
              ],
              "platforms": [
                {
                  "name": "Azure AKS cluster",
                  "deploymentModel": "cloud",
                  "provider": "azure",
                  "type": "kubernetes",
                  "locations": [ { "name": "eastus", "default": true }, { "name": "northcentralus" } ],
                  "attributes": [
                    {
                      "type": "logging",
                      "fields": [
                        { "environment": "production", "region": "eastus", "name": "kubernetes.cluster",
                          "value": "aks-prod-eastus" },
                        { "environment": "dev", "name": "kubernetes.cluster", "value": "aks-dev" }
                      ]
                    }
                  ]
                }
              ],
              "systems": [
                {
                  "name": "Payment API",
                  "type": "application",
                  "platform": "Azure AKS cluster",
                  "attributes": [ { "tool": "Splunk", "fields": [ { "name": "kubernetes.namespace", "value": "payments" } ] } ],
                  "metadata": { "owner": "Payments", "language": "Java", "identifierField": "orderId" }
                }
              ]
            }""";

    public static final String INVESTIGATION_A = """
            {
              "identifier": "ord-2026-7f3a",
              "workflowId": 1,
              "environmentId": 3,
              "region": "eastus",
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
              "step": 3,
              "data": {
                "productName": "Payments Platform",
                "defaultMode": "ai_assisted",
                "tools": [ { "name": "Splunk", "vendor": "splunk", "baseUrl": "https://splunk.example.com" } ]
              }
            }""";

    private ApiExamples() {
    }

    public static final String DEFINITION_PLATFORMS = """
            {"content": "[{\\"name\\": \\"Azure AKS\\", \\"deploymentModel\\": \\"cloud\\", \\"provider\\": \\"azure\\"}]",
             "mode": "merge", "dryRun": false}""";

    public static final String DEFINITION_SYSTEMS = """
            {"content": "[{\\"name\\": \\"Payment API\\", \\"type\\": \\"application\\", \\"platform\\": \\"Azure AKS\\"}]",
             "mode": "merge", "dryRun": false}""";

    public static final String DEFINITION_WORKFLOWS = """
            {"content": "[{\\"name\\": \\"Create Payment\\", \\"entryPoint\\": {\\"system\\": \\"API Gateway\\", \
            \\"method\\": \\"POST\\", \\"endpoint\\": \\"/payments\\"}, \
            \\"systems\\": [\\"API Gateway\\", \\"Payment API\\"]}]",
             "mode": "merge", "createMissingSystems": false}""";
}
