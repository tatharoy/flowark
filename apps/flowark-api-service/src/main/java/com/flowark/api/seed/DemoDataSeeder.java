package com.flowark.api.seed;

import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.service.DashboardLinkService;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.service.ProductService;
import com.flowark.api.service.SettingsService;
import com.flowark.api.service.SystemService;
import com.flowark.api.service.ToolService;
import com.flowark.api.service.WorkflowService;
import com.flowark.api.support.JsonSupport;
import com.flowark.model.dashboardlink.DashboardLinkRequest;
import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ThemeMode;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import com.flowark.model.setup.LogSchemaEntry;
import com.flowark.model.setup.SetupData;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.ToolSelection;
import com.flowark.model.system.ExternalInfo;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import com.flowark.model.topology.NodeLayout;
import com.flowark.model.topology.TopologyLayout;
import com.flowark.model.topology.Viewport;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.CorrelationMapping;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.LogHeader;
import com.flowark.model.workflow.LogHints;
import com.flowark.model.workflow.LogHintsRequest;
import com.flowark.model.workflow.LogHintsResponse;
import com.flowark.model.workflow.LogIndicator;
import com.flowark.model.workflow.LogOutcome;
import com.flowark.model.workflow.LogParam;
import com.flowark.model.workflow.RequestSpec;
import com.flowark.model.workflow.ResponseSpec;
import com.flowark.model.workflow.WorkflowRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads a fully populated demo data set on startup: two products with environments, tools (one per vendor),
 * systems of every type, enriched workflows, dashboard links and settings. Everything goes through the normal
 * services, so it is validated like real input. It runs in one transaction and is skipped when already loaded.
 */
@Component
@ConditionalOnProperty(name = "flowark.seed.enabled", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    public static final String DEMO_PRODUCT = "Flowark Demo";
    public static final String SECOND_PRODUCT = "Logistics Platform";

    private static final Logger LOG = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final ProductService products;
    private final ProductRepository productRepository;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final SystemService systems;
    private final WorkflowService workflows;
    private final DashboardLinkService dashboardLinks;
    private final SettingsService settings;
    private final JsonSupport json;
    private final TransactionTemplate transaction;

    public DemoDataSeeder(ProductService products, ProductRepository productRepository,
                          EnvironmentService environments, ToolService tools, SystemService systems,
                          WorkflowService workflows, DashboardLinkService dashboardLinks, SettingsService settings,
                          JsonSupport json, TransactionTemplate transaction) {
        this.products = products;
        this.productRepository = productRepository;
        this.environments = environments;
        this.tools = tools;
        this.systems = systems;
        this.workflows = workflows;
        this.dashboardLinks = dashboardLinks;
        this.settings = settings;
        this.json = json;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (productRepository.existsByNameIgnoreCase(DEMO_PRODUCT)) {
            LOG.info("Demo data already present; skipping seed");
            return;
        }
        transaction.executeWithoutResult(status -> {
            seedDemoProduct();
            seedSecondProduct();
        });
        LOG.info("Demo data loaded: products '{}' and '{}'", DEMO_PRODUCT, SECOND_PRODUCT);
    }

    // ---- Flowark Demo -------------------------------------------------------------------------------------------

    private void seedDemoProduct() {
        long product = products.create(new ProductRequest(DEMO_PRODUCT,
                "Payments and order fulfilment platform used to demonstrate Flowark investigations.", null, null)).id();
        long dev = environment(product, "dev", "Development", 1);
        long staging = environment(product, "staging", "Staging", 2);
        long prod = environment(product, "production", "Production", 3);
        Set<Long> allEnvs = Set.of(dev, staging, prod);

        long splunk = tool(product, "Splunk", ToolCategory.LOGGING, ToolVendor.SPLUNK, "correlationId", "main", null,
                null, urls(dev, "https://splunk-dev.example.com", staging, "https://splunk-stg.example.com",
                        prod, "https://splunk.example.com"));
        long datadog = tool(product, "Datadog", ToolCategory.APM, ToolVendor.DATADOG, "correlationId", null, null,
                null, urls(dev, "https://app.datadoghq.com", staging, "https://app.datadoghq.com",
                        prod, "https://app.datadoghq.com"));
        long kibana = tool(product, "Kibana", ToolCategory.LOGGING, ToolVendor.ELK, "correlation_id", "logs-*", null,
                null, urls(dev, "https://kibana-dev.example.com", staging, "https://kibana-stg.example.com",
                        prod, "https://kibana.example.com"));
        long dynatrace = tool(product, "Dynatrace", ToolCategory.TRACING, ToolVendor.DYNATRACE, "correlationId",
                null, null, null, urls(staging, "https://dt-stg.example.live.dynatrace.com",
                        prod, "https://dt.example.live.dynatrace.com"));
        long grafana = tool(product, "Grafana", ToolCategory.METRICS, ToolVendor.GRAFANA, "correlationId", null, null,
                Map.of("datasource", "loki"), urls(dev, "https://grafana-dev.example.com",
                        staging, "https://grafana-stg.example.com", prod, "https://grafana.example.com"));
        long cloudwatch = tool(product, "CloudWatch", ToolCategory.LOGGING, ToolVendor.CLOUDWATCH, "requestId", null,
                null, Map.of("region", "us-east-1"), urls(staging, "https://console.aws.amazon.com",
                        prod, "https://console.aws.amazon.com"));
        long portal = tool(product, "Internal Log Portal", ToolCategory.LOGGING, ToolVendor.CUSTOM, "traceId", null,
                "{{base_url}}/search?field={{identifier_field}}&value={{correlation_id}}"
                        + "&from={{time_from}}&to={{time_to}}", null,
                urls(staging, "https://logs-stg.example.com", prod, "https://logs.example.com"));

        system(product, "Edge Load Balancer", SystemType.LOAD_BALANCER, "NGINX", "AWS ALB", "Platform",
                null, null, null, null, allEnvs);
        long gateway = system(product, "API Gateway", SystemType.API_GATEWAY, "Kong", "EKS", "Platform", datadog,
                null, "requestId", "https://git.example.com/platform/api-gateway", allEnvs);
        long paymentApi = system(product, "Payment API", SystemType.MICROSERVICE, "Spring Boot", "EKS", "Payments",
                splunk, "payments", "orderId", "https://git.example.com/payments/payment-api", allEnvs);
        long fraud = system(product, "Fraud Check Lambda", SystemType.LAMBDA, "Python", "AWS Lambda", "Risk",
                cloudwatch, "/aws/lambda/fraud-check", "requestId", null, Set.of(staging, prod));
        long paymentsDb = system(product, "Payments DB", SystemType.DATABASE, "PostgreSQL", "RDS", "Payments",
                datadog, null, null, null, allEnvs);
        long stripe = externalSystem(product, Set.of(staging, prod));
        long kafka = system(product, "Kafka Order Events", SystemType.MESSAGE_BROKER, "Kafka", "MSK", "Platform",
                kibana, "kafka-*", null, null, allEnvs);
        long orderApi = system(product, "Order API", SystemType.MICROSERVICE, "Spring Boot", "EKS", "Orders", splunk,
                "orders", "orderId", "https://git.example.com/orders/order-api", allEnvs);
        long ordersDb = system(product, "Orders DB", SystemType.DATABASE, "PostgreSQL", "RDS", "Orders", datadog,
                null, null, null, allEnvs);
        long warehouse = system(product, "Warehouse Consumer", SystemType.MICROSERVICE, "Spring Boot", "EKS",
                "Fulfilment", kibana, "warehouse-*", "correlation_id",
                "https://git.example.com/fulfilment/warehouse-consumer", allEnvs);
        long redis = system(product, "Redis Cache", SystemType.CACHE, "Redis", "ElastiCache", "Platform", grafana,
                null, null, null, allEnvs);
        long notify = system(product, "Notification Service", SystemType.MICROSERVICE, "Node.js", "EKS", "Engagement",
                portal, null, "traceId", "https://git.example.com/engagement/notifications", Set.of(staging, prod));
        long hub = system(product, "Integration Hub", SystemType.INTEGRATION_PLATFORM, "MuleSoft", "CloudHub",
                "Integration", dynatrace, null, null, null, Set.of(staging, prod));
        system(product, "Mesh Ingress", SystemType.SERVICE_MESH, "Istio", "EKS", "Platform", null, null, null, null,
                allEnvs);

        long createPayment = createPaymentWorkflow(product, gateway, paymentApi, fraud, paymentsDb, stripe, kafka,
                notify);
        long history = workflows.create(product, new WorkflowRequest("Payment History", "Read a customer's payments.",
                new EntryPoint(gateway, HttpMethod.GET, "/api/v1/payments/{id}"), true, Set.of("payments"),
                List.of(gateway, paymentApi, redis, paymentsDb),
                List.of(http(gateway, paymentApi, "GET /payments/{id}", "paymentId", List.of(), List.of(200),
                                List.of(404, 500), List.of("amount", "status"), "X-Correlation-ID", "correlationId"),
                        connection(paymentApi, redis, Protocol.DATABASE_READ, ConnectionMode.SYNC, "GET payment:{id}",
                                new CorrelationMapping("paymentId", "cacheKey")),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_READ, ConnectionMode.SYNC,
                                "SELECT payment", null)), null)).id();
        long placeOrder = workflows.create(product, new WorkflowRequest("Place Order",
                "Order creation through to warehouse fulfilment.",
                new EntryPoint(gateway, HttpMethod.POST, "/api/v1/orders"), false, Set.of("orders", "critical"),
                List.of(gateway, orderApi, ordersDb, kafka, warehouse, hub),
                List.of(http(gateway, orderApi, "POST /orders", "orderId", List.of("sku", "quantity"), List.of(201),
                                List.of(400, 409, 500), List.of("orderId", "status"), "X-Correlation-ID",
                                "correlationId"),
                        connection(orderApi, ordersDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC, "INSERT order",
                                null),
                        kafkaConnection(orderApi, kafka, "orders.created", null,
                                new CorrelationMapping("orderId", "messageKey")),
                        kafkaConnection(kafka, warehouse, "orders.created", "warehouse-consumer-group",
                                new CorrelationMapping("messageKey", "orderId")),
                        connection(warehouse, hub, Protocol.HTTP, ConnectionMode.ASYNC, "POST /shipments",
                                new CorrelationMapping("orderId", "shipmentRef"))), null)).id();
        long refund = workflows.create(product, new WorkflowRequest("Refund Payment", "Refund a settled payment.",
                new EntryPoint(paymentApi, HttpMethod.POST, "/api/v1/refunds"), false, Set.of("payments"),
                List.of(paymentApi, stripe, paymentsDb, notify),
                List.of(connection(paymentApi, stripe, Protocol.HTTP, ConnectionMode.SYNC, "POST /v1/refunds",
                                new CorrelationMapping("paymentId", "charge")),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "UPDATE payment", null),
                        connection(paymentApi, notify, Protocol.HTTP, ConnectionMode.ASYNC, "POST /notify", null)),
                null)).id();

        link(product, paymentApi, prod, createPayment, grafana, "Latency and errors",
                "https://grafana.example.com/d/pay-latency", "p50/p95/p99 and error rate", 1);
        link(product, paymentApi, prod, null, grafana, "JVM metrics", "https://grafana.example.com/d/pay-jvm",
                "Heap, GC and threads", 2);
        link(product, paymentApi, staging, createPayment, grafana, "Latency and errors (staging)",
                "https://grafana-stg.example.com/d/pay-latency", null, 1);
        link(product, paymentsDb, prod, createPayment, datadog, "Database health",
                "https://app.datadoghq.com/dashboard/payments-db", "Connections and slow queries", 1);
        link(product, gateway, prod, createPayment, datadog, "Gateway overview",
                "https://app.datadoghq.com/dashboard/api-gateway", null, 1);
        link(product, gateway, prod, history, datadog, "Gateway read traffic",
                "https://app.datadoghq.com/dashboard/api-gateway-reads", null, 2);
        link(product, fraud, prod, createPayment, cloudwatch, "Lambda duration and errors",
                "https://console.aws.amazon.com/cloudwatch/home#dashboards:name=fraud-check", null, 1);
        link(product, kafka, prod, placeOrder, grafana, "Consumer lag",
                "https://grafana.example.com/d/kafka-lag", "Lag per consumer group", 1);
        link(product, orderApi, prod, placeOrder, grafana, "Order throughput",
                "https://grafana.example.com/d/orders-throughput", null, 1);
        link(product, warehouse, prod, placeOrder, grafana, "Warehouse processing",
                "https://grafana.example.com/d/warehouse", null, 1);
        link(product, redis, prod, history, grafana, "Cache hit ratio", "https://grafana.example.com/d/redis",
                null, 1);
        link(product, stripe, prod, refund, null, "Stripe status page", "https://status.stripe.example.com",
                "Vendor health", 1);
        link(product, notify, prod, refund, portal, "Notification delivery",
                "https://logs.example.com/dashboards/notifications", null, 1);
        link(product, ordersDb, staging, null, datadog, "Orders DB (staging)",
                "https://app.datadoghq.com/dashboard/orders-db-stg", null, 1);

        completeConfiguration(product, prod, splunk);
    }

    private long createPaymentWorkflow(long product, long gateway, long paymentApi, long fraud, long paymentsDb,
                                       long stripe, long kafka, long notify) {
        List<ConnectionRequest> connections = List.of(
                http(gateway, paymentApi, "POST /payments", "orderId", List.of("amount", "currency", "customerId"),
                        List.of(201), List.of(400, 422, 500), List.of("paymentId", "status"), "X-Correlation-ID",
                        "correlationId"),
                new ConnectionRequest(paymentApi, fraud, Protocol.HTTP, ConnectionMode.SYNC, "POST /fraud/check",
                        new RequestSpec("orderId", List.of("amount", "customerId")),
                        new ResponseSpec(List.of(200), List.of(500, 503), List.of("decision", "score")),
                        new CorrelationMapping("orderId", "transactionRef"), null),
                connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC, "INSERT payment",
                        null),
                connection(paymentApi, stripe, Protocol.HTTP, ConnectionMode.SYNC, "POST /v1/charges",
                        new CorrelationMapping("orderId", "metadata.order_id")),
                kafkaConnection(paymentApi, kafka, "payments.completed", null,
                        new CorrelationMapping("paymentId", "messageKey")),
                kafkaConnection(kafka, notify, "payments.completed", "notification-group",
                        new CorrelationMapping("messageKey", "paymentId")));
        TopologyLayout layout = new TopologyLayout(List.of(new NodeLayout(gateway, 40, 160),
                new NodeLayout(paymentApi, 340, 160), new NodeLayout(fraud, 640, 20),
                new NodeLayout(paymentsDb, 640, 160), new NodeLayout(stripe, 640, 300),
                new NodeLayout(kafka, 940, 160), new NodeLayout(notify, 1240, 160)), new Viewport(0, 0, 0.9));
        return workflows.create(product, new WorkflowRequest("Create Payment",
                "Customer payment from the gateway to fraud check, card charge and notification.",
                new EntryPoint(gateway, HttpMethod.POST, "/api/v1/payments"), true, Set.of("payments", "critical"),
                List.of(gateway, paymentApi, fraud, paymentsDb, stripe, kafka, notify), connections, layout)).id();
    }

    private long externalSystem(long product, Set<Long> envs) {
        ExternalInfo info = new ExternalInfo("Stripe Support", "support@stripe.example.com", "#vendor-stripe",
                "https://docs.stripe.example.com/api", "99.99% monthly", "Stripe",
                "Open a P1 ticket for charge failures lasting more than 5 minutes.");
        return systems.create(product, new SystemRequest("Stripe API", "Third-party card processor.",
                SystemType.EXTERNAL_API, "REST", "Stripe", "Payments", null, null, null, null, "cloud",
                Map.of("region", "global"), Boundary.EXTERNAL, info, envs)).id();
    }

    private void completeConfiguration(long product, long defaultEnvironment, long primaryTool) {
        products.update(product, new ProductRequest(DEMO_PRODUCT,
                "Payments and order fulfilment platform used to demonstrate Flowark investigations.",
                defaultEnvironment, primaryTool));
        settings.updateEssential(product, new EssentialSettings(DEMO_PRODUCT,
                List.of("Payments", "Orders", "Platform", "Risk", "Fulfilment", "SRE"), ThemeMode.SYSTEM));
        settings.updateAnalysis(product, new AnalysisSettings(true,
                List.of("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "\\b\\d{13,16}\\b", "\\b\\d{3}-\\d{2}-\\d{4}\\b"),
                Map.of("splunkUrl", "https://splunk.example.com", "requestTimeoutSeconds", "30")));
        settings.updateAdvanced(product, new AdvancedSettings("none", null, null, false, 60, "bezier", "md",
                "horizontal"));
        Product entity = productRepository.findById(product).orElseThrow();
        SetupData data = new SetupData(DEMO_PRODUCT, "links_only",
                List.of(new ToolSelection("Splunk", ToolVendor.SPLUNK, "https://splunk.example.com")),
                List.of(new LogSchemaEntry("Splunk", "correlationId", "main")));
        entity.setSetupState(json.write(new SetupStateDto(5, true, data)));
        entity.setSetupCompleted(true);
        productRepository.save(entity);
    }

    // ---- Logistics Platform -------------------------------------------------------------------------------------

    private void seedSecondProduct() {
        long product = products.create(new ProductRequest(SECOND_PRODUCT,
                "Shipment tracking, a smaller product showing that data is isolated per product.", null, null)).id();
        long prod = environment(product, "production", "Production", 1);
        long datadog = tool(product, "Datadog", ToolCategory.APM, ToolVendor.DATADOG, "correlationId", null, null,
                null, urls(prod, "https://app.datadoghq.com"));
        long shipmentApi = system(product, "Shipment API", SystemType.MICROSERVICE, "Spring Boot", "AKS",
                "Logistics", datadog, null, "shipmentId", "https://git.example.com/logistics/shipment-api",
                Set.of(prod));
        long trackingDb = system(product, "Tracking DB", SystemType.DATABASE, "PostgreSQL", "Azure SQL MI",
                "Logistics", datadog, null, null, null, Set.of(prod));
        long workflow = workflows.create(product, new WorkflowRequest("Track Shipment", "Look up a shipment's status.",
                new EntryPoint(shipmentApi, HttpMethod.GET, "/api/v1/shipments/{id}"), false, Set.of("logistics"),
                List.of(shipmentApi, trackingDb),
                List.of(connection(shipmentApi, trackingDb, Protocol.DATABASE_READ, ConnectionMode.SYNC,
                        "SELECT shipment", new CorrelationMapping("shipmentId", "id"))), null)).id();
        link(product, shipmentApi, prod, workflow, datadog, "Shipment API overview",
                "https://app.datadoghq.com/dashboard/shipment-api", null, 1);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private long environment(long product, String name, String label, int order) {
        return environments.create(product, new EnvironmentRequest(name, label, order)).id();
    }

    private static List<ToolEnvironmentDto> urls(long env1, String url1) {
        return List.of(new ToolEnvironmentDto(env1, url1));
    }

    private static List<ToolEnvironmentDto> urls(long env1, String url1, long env2, String url2) {
        return List.of(new ToolEnvironmentDto(env1, url1), new ToolEnvironmentDto(env2, url2));
    }

    private static List<ToolEnvironmentDto> urls(long env1, String url1, long env2, String url2, long env3,
                                                 String url3) {
        return List.of(new ToolEnvironmentDto(env1, url1), new ToolEnvironmentDto(env2, url2),
                new ToolEnvironmentDto(env3, url3));
    }

    private long tool(long product, String name, ToolCategory category, ToolVendor vendor, String identifierField,
                      String logIndex, String template, Map<String, String> variables,
                      List<ToolEnvironmentDto> environmentUrls) {
        return tools.create(product, new ToolRequest(name, category, vendor, null, identifierField, logIndex,
                template, variables, environmentUrls)).id();
    }

    private long system(long product, String name, SystemType type, String framework, String platform, String team,
                        Long toolId, String logIndex, String identifierField, String repository, Set<Long> envs) {
        return systems.create(product, new SystemRequest(name, null, type, framework, platform, team, toolId,
                logIndex, identifierField, repository, null, null, Boundary.INTERNAL, null, envs)).id();
    }

    private void link(long product, long system, long environment, Long workflow, Long tool, String name, String url,
                      String description, int order) {
        dashboardLinks.create(product, new DashboardLinkRequest(system, environment, workflow, tool, name, url,
                description, order));
    }

    private static ConnectionRequest connection(long from, long to, Protocol protocol, ConnectionMode mode,
                                                String label, CorrelationMapping correlation) {
        return new ConnectionRequest(from, to, protocol, mode, label, null, null, correlation, null);
    }

    private static ConnectionRequest http(long from, long to, String label, String identifierField,
                                          List<String> fields, List<Integer> success, List<Integer> errors,
                                          List<String> responseFields, String header, String headerAlias) {
        LogHints hints = new LogHints(
                new LogHintsRequest(null, null, List.of(new LogParam(identifierField, "body", null)),
                        List.of(new LogHeader(header, headerAlias))),
                new LogHintsResponse(new LogOutcome(success, null, null, List.of(new LogIndicator("status", "*"))),
                        new LogOutcome(errors, List.of(500, 503), null,
                                List.of(new LogIndicator("errorCode", "*")))));
        return new ConnectionRequest(from, to, Protocol.HTTP, ConnectionMode.SYNC, label,
                new RequestSpec(identifierField, fields), new ResponseSpec(success, errors, responseFields),
                new CorrelationMapping(identifierField, identifierField), hints);
    }

    private static ConnectionRequest kafkaConnection(long from, long to, String topic, String consumerGroup,
                                                     CorrelationMapping correlation) {
        LogHints hints = new LogHints(
                new LogHintsRequest(topic, consumerGroup, List.of(new LogParam("orderId", "messageKey", null)),
                        List.of(new LogHeader("correlationId", "correlationId"))),
                new LogHintsResponse(new LogOutcome(null, null, null,
                        List.of(new LogIndicator("offset", "*"), new LogIndicator("partition", "*"))),
                        new LogOutcome(null, null, true, List.of(new LogIndicator("error", "*")))));
        return new ConnectionRequest(from, to, Protocol.KAFKA, ConnectionMode.ASYNC, topic,
                new RequestSpec(correlation.upstreamField(), List.of()), null, correlation, hints);
    }
}
