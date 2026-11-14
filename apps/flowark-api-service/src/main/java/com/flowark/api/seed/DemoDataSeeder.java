package com.flowark.api.seed;

import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.service.PlatformService;
import com.flowark.api.service.OrganizationService;
import com.flowark.api.service.ProductService;
import com.flowark.api.service.SettingsService;
import com.flowark.api.service.SystemService;
import com.flowark.api.service.ToolService;
import com.flowark.api.service.WorkflowService;
import com.flowark.api.support.JsonSupport;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.ThemeMode;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import com.flowark.model.setup.SetupData;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.ToolSelection;
import com.flowark.model.system.SystemDto;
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
import java.util.LinkedHashMap;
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
 * platforms, systems of every category, enriched workflows, dashboards and settings. Everything goes through the
 * normal services, so it is validated like real input. It runs in one transaction and is skipped when already
 * loaded.
 */
@Component
@ConditionalOnProperty(name = "flowark.seed.enabled", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    public static final String DEMO_PRODUCT = "Flowark Demo";
    public static final String SECOND_PRODUCT = "Logistics Platform";

    private static final Logger LOG = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final String DEMO_DESCRIPTION =
            "Payments and order fulfilment platform used to demonstrate Flowark investigations.";
    private static final String CLUSTER_FIELD = "kubernetes.cluster";
    private static final String CLUSTER_STAGING = "eks-staging";
    private static final String US_EAST = "us-east-1";
    private static final String EU_WEST = "eu-west-1";
    private static final String GRAFANA_HOST = "https://grafana.example.com/d/";
    private static final String DATADOG_HOST = "https://app.datadoghq.com/dashboard/";
    private static final String SPRING_BOOT = "Spring Boot";
    private static final String PAYMENTS = "Payments";
    private static final String PLATFORM_TEAM = "Platform";
    private static final String CREATE_PAYMENT = "Create Payment";
    private static final String PAYMENT_HISTORY = "Payment History";
    private static final String PLACE_ORDER = "Place Order";
    private static final String REFUND_PAYMENT = "Refund Payment";

    private final ProductService products;
    private final ProductRepository productRepository;
    private final OrganizationService organizations;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final PlatformService platforms;
    private final SystemService systems;
    private final WorkflowService workflows;
    private final SettingsService settings;
    private final JsonSupport json;
    private final TransactionTemplate transaction;

    private long organizationId;

    public DemoDataSeeder(ProductService products, ProductRepository productRepository,
                          OrganizationService organizations, EnvironmentService environments, ToolService tools,
                          PlatformService platforms, SystemService systems, WorkflowService workflows,
                          SettingsService settings, JsonSupport json, TransactionTemplate transaction) {
        this.products = products;
        this.productRepository = productRepository;
        this.organizations = organizations;
        this.environments = environments;
        this.tools = tools;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.settings = settings;
        this.json = json;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (productRepository.existsByNameIgnoreCase(DEMO_PRODUCT)) {
            LOG.info("Demo data already present; skipping seed");
            transaction.executeWithoutResult(status -> topUp());
            return;
        }
        transaction.executeWithoutResult(status -> {
            organizationId = organizations.create(new com.flowark.model.organization.OrganizationRequest(
                    "Demo Organization", "Owns the environments and tools shared by the demo products.", null)).id();
            seedDemoProduct();
            seedSecondProduct();
        });
        LOG.info("Demo data loaded: products '{}' and '{}'", DEMO_PRODUCT, SECOND_PRODUCT);
    }

    // ---- Flowark Demo -------------------------------------------------------------------------------------------

    private void seedDemoProduct() {
        long product = products.create(new ProductRequest(DEMO_PRODUCT, DEMO_DESCRIPTION, null, null, null, null, null,
                null, organizationId)).id();
        long dev = environment(product, "dev", "Development", false);
        long staging = environment(product, "staging", "Staging", false);
        long prod = environment(product, "production", "Production", true);
        Set<Long> allEnvs = Set.of(dev, staging, prod);
        Set<Long> upperEnvs = Set.of(staging, prod);

        long splunk = tool(product, "Splunk", ToolCategory.LOGGING, "splunk", null, null,
                urls(dev, "https://splunk-dev.example.com", staging, "https://splunk-stg.example.com",
                        prod, "https://splunk.example.com"));
        // Datadog is used for log search in this demo (an APM entry that says so in its links)
        long datadog = tool(product, "Datadog", ToolCategory.APM, "datadog", null, null,
                urls(dev, "https://app.datadoghq.com", staging, "https://app.datadoghq.com",
                        prod, "https://app.datadoghq.com"), LinkKind.LOG_SEARCH);
        // APM and traces: a service health page, a trace search and a problems page (the Datadog entry above is for logs)
        long datadogApm = tool(product, "Datadog APM", ToolCategory.APM, "datadog", null, null,
                urls(dev, "https://app.datadoghq.com", staging, "https://app.datadoghq.com",
                        prod, "https://app.datadoghq.com"), LinkKind.SERVICE, LinkKind.TRACE, LinkKind.PROBLEMS);
        long kibana = tool(product, "Kibana", ToolCategory.LOGGING, "elk", null, null,
                urls(dev, "https://kibana-dev.example.com", staging, "https://kibana-stg.example.com",
                        prod, "https://kibana.example.com"));
        long dynatrace = tool(product, "Dynatrace", ToolCategory.TRACING, "dynatrace", null, null,
                urls(staging, "https://dt-stg.example.live.dynatrace.com",
                        prod, "https://dt.example.live.dynatrace.com"));
        long grafana = tool(product, "Grafana", ToolCategory.METRICS, "grafana", null,
                Map.of("datasource", "loki"), urls(dev, "https://grafana-dev.example.com",
                        staging, "https://grafana-stg.example.com", prod, "https://grafana.example.com"),
                LinkKind.LOG_SEARCH);
        long cloudwatch = tool(product, "CloudWatch", ToolCategory.LOGGING, "cloudwatch", null,
                Map.of("region", US_EAST), urls(staging, "https://console.aws.amazon.com",
                        prod, "https://console.aws.amazon.com"));
        long portal = tool(product, "Internal Log Portal", ToolCategory.LOGGING, "custom",
                "{{base_url}}/search?field={{identifier_field}}&value={{correlation_id}}"
                        + "&from={{time_from}}&to={{time_to}}{{filters}}", null,
                urls(staging, "https://logs-stg.example.com", prod, "https://logs.example.com"));

        long eks = platform(product, "AWS EKS cluster", DeploymentModel.CLOUD, CloudProvider.AWS,
                PlatformType.KUBERNETES,
                List.of(new Location(US_EAST, "N. Virginia", true), new Location(EU_WEST, "Ireland", false)), allEnvs,
                List.of(entry(ToolCategory.LOGGING, null,
                        field(dev, null, CLUSTER_FIELD, "eks-dev"), field(staging, null, CLUSTER_FIELD, CLUSTER_STAGING),
                        field(prod, US_EAST, CLUSTER_FIELD, "eks-prod-use1"),
                        field(prod, EU_WEST, CLUSTER_FIELD, "eks-prod-euw1"))),
                List.of(dashboard("EKS cluster overview", "https://dt.example.live.dynatrace.com/d/eks", dynatrace,
                        prod, null, null)));
        long lambda = platform(product, "AWS Lambda", DeploymentModel.CLOUD, CloudProvider.AWS, PlatformType.SERVERLESS,
                List.of(new Location(US_EAST, "N. Virginia", true)), upperEnvs, List.of(), List.of());
        long data = platform(product, "AWS data services", DeploymentModel.CLOUD, CloudProvider.AWS, PlatformType.OTHER,
                List.of(new Location(US_EAST, "N. Virginia", true)), allEnvs, List.of(), List.of());
        long msk = platform(product, "AWS MSK", DeploymentModel.CLOUD, CloudProvider.AWS, PlatformType.EVENT_STREAMING,
                List.of(new Location(US_EAST, "N. Virginia", true)), allEnvs, List.of(), List.of());
        long cloudhub = platform(product, "MuleSoft CloudHub", DeploymentModel.SAAS, null,
                PlatformType.INTEGRATION, List.of(),
                upperEnvs, List.of(), List.of());
        long stripePlatform = privatePlatform(product, "Stripe", DeploymentModel.SAAS, null,
                PlatformType.PAYMENTS, List.of(),
                upperEnvs, List.of(), List.of());

        system(product, "Edge Load Balancer", eks, "application", null, null,
                meta("owner", PLATFORM_TEAM, "framework", "NGINX", "kind", "load_balancer"), List.of());
        long gateway = system(product, "API Gateway", eks, "application", datadog,
                List.of(field(null, null, "kubernetes.namespace", "gateway")),
                meta("owner", PLATFORM_TEAM, "framework", "Kong", "identifierField", "requestId",
                        "repository", "https://git.example.com/platform/api-gateway"),
                List.of(dashboard("Gateway overview", DATADOG_HOST + "api-gateway", datadog, prod, CREATE_PAYMENT, null),
                        dashboard("Gateway read traffic", DATADOG_HOST + "api-gateway-reads", datadog, prod,
                                PAYMENT_HISTORY, null)));
        long paymentApi = system(product, "Payment API", eks, "application", splunk,
                List.of(field(null, null, "kubernetes.namespace", "payments")),
                meta("owner", PAYMENTS, "language", "Java", "framework", SPRING_BOOT, "logIndex", "payments",
                        "identifierField", "orderId", "repository", "https://git.example.com/payments/payment-api"),
                List.of(dashboard("Latency and errors", GRAFANA_HOST + "pay-latency", grafana, prod, CREATE_PAYMENT,
                                "p50/p95/p99 and error rate"),
                        dashboard("JVM metrics", GRAFANA_HOST + "pay-jvm", grafana, prod, null, "Heap, GC and threads"),
                        dashboard("Latency and errors (staging)", "https://grafana-stg.example.com/d/pay-latency",
                                grafana, staging, CREATE_PAYMENT, null)));
        long fraud = system(product, "Fraud Check Lambda", lambda, "application", cloudwatch, null,
                meta("owner", "Risk", "language", "Python", "logIndex", "/aws/lambda/fraud-check",
                        "identifierField", "requestId", "kind", "lambda"),
                List.of(dashboard("Lambda duration and errors",
                        "https://console.aws.amazon.com/cloudwatch/home#dashboards:name=fraud-check", cloudwatch, prod,
                        CREATE_PAYMENT, null)));
        long paymentsDb = system(product, "Payments DB", data, "database", datadog, null,
                meta("owner", PAYMENTS, "databasetype", "PostgreSQL", "dbName", "payments"),
                List.of(dashboard("Database health", DATADOG_HOST + "payments-db", datadog, prod, CREATE_PAYMENT,
                        "Connections and slow queries")));
        long stripe = systems.create(product, new SystemRequest("Stripe API", "Third-party card processor.",
                stripePlatform, "application", List.of(), List.of(dashboard("Stripe status page",
                        "https://status.stripe.example.com", null, prod, REFUND_PAYMENT, "Vendor health")),
                meta("owner", PAYMENTS, "boundary", "external", "kind", "external_api", "externalInfo",
                        Map.of("ownerTeam", "Stripe Support", "pointOfContact", "support@stripe.example.com",
                                "escalationChannel", "#vendor-stripe", "docsUrl", "https://docs.stripe.example.com/api",
                                "sla", "99.99% monthly", "vendorName", "Stripe",
                                "notes", "Open a P1 ticket for charge failures lasting more than 5 minutes.")))).id();
        apmService(product, gateway, datadogApm, "api-gateway");
        apmService(product, paymentApi, datadogApm, "payment-api");
        apmService(product, paymentsDb, datadogApm, "payments-db");
        long kafka = system(product, "Kafka Order Events", msk, "messaging", kibana, null,
                meta("owner", PLATFORM_TEAM, "logIndex", "kafka-*", "topic", "orders.created"),
                List.of(dashboard("Consumer lag", GRAFANA_HOST + "kafka-lag", grafana, prod, PLACE_ORDER,
                        "Lag per consumer group")));
        long orderApi = system(product, "Order API", eks, "application", splunk,
                List.of(field(null, null, "kubernetes.namespace", "orders")),
                meta("owner", "Orders", "language", "Java", "framework", SPRING_BOOT, "logIndex", "orders",
                        "identifierField", "orderId", "repository", "https://git.example.com/orders/order-api"),
                List.of(dashboard("Order throughput", GRAFANA_HOST + "orders-throughput", grafana, prod, PLACE_ORDER,
                        null)));
        long ordersDb = system(product, "Orders DB", data, "database", datadog, null,
                meta("owner", "Orders", "databasetype", "PostgreSQL", "dbName", "orders"),
                List.of(dashboard("Orders DB (staging)", DATADOG_HOST + "orders-db-stg", datadog, staging, null, null)));
        long warehouse = system(product, "Warehouse Consumer", eks, "application", kibana, null,
                meta("owner", "Fulfilment", "language", "Java", "framework", SPRING_BOOT, "logIndex", "warehouse-*",
                        "identifierField", "correlation_id",
                        "repository", "https://git.example.com/fulfilment/warehouse-consumer"),
                List.of(dashboard("Warehouse processing", GRAFANA_HOST + "warehouse", grafana, prod, PLACE_ORDER,
                        null)));
        long redis = system(product, "Redis Cache", data, "other", grafana, null,
                meta("owner", PLATFORM_TEAM, "kind", "cache"),
                List.of(dashboard("Cache hit ratio", GRAFANA_HOST + "redis", grafana, prod, PAYMENT_HISTORY, null)));
        long notify = system(product, "Notification Service", eks, "application", portal, null,
                meta("owner", "Engagement", "language", "JavaScript", "framework", "Node.js", "identifierField", "traceId",
                        "repository", "https://git.example.com/engagement/notifications"),
                List.of(dashboard("Notification delivery", "https://logs.example.com/dashboards/notifications", portal,
                        prod, REFUND_PAYMENT, null)));
        long hub = system(product, "Integration Hub", cloudhub, "application", dynatrace, null,
                meta("owner", "Integration", "framework", "MuleSoft", "kind", "integration_platform"), List.of());
        system(product, "Mesh Ingress", eks, "application", null, null,
                meta("owner", PLATFORM_TEAM, "framework", "Istio", "kind", "service_mesh"), List.of());

        long createPayment = createPaymentWorkflow(product, gateway, paymentApi, fraud, paymentsDb, stripe, kafka,
                notify);
        workflows.create(product, new WorkflowRequest(PAYMENT_HISTORY, "Read a customer's payments.",
                new EntryPoint(gateway, HttpMethod.GET, "/api/v1/payments/{id}"), true, Set.of("payments"),
                List.of(gateway, paymentApi, redis, paymentsDb),
                List.of(http(gateway, paymentApi, "GET /payments/{id}", "paymentId", List.of(), List.of(200),
                                List.of(404, 500), List.of("amount", "status"), "X-Correlation-ID", "correlationId"),
                        connection(paymentApi, redis, Protocol.CACHE_READ, ConnectionMode.SYNC, "GET payment:{id}",
                                new CorrelationMapping("paymentId", "cacheKey")),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_READ, ConnectionMode.SYNC,
                                "SELECT payment", null)), null, null, null, null));
        workflows.create(product, new WorkflowRequest("Nightly Settlement Report",
                "Scheduled job that totals the day's payments and publishes the settlement report.",
                new EntryPoint(paymentApi, null, "0 2 * * *", EntryType.SCHEDULE), false, Set.of("payments", "batch"),
                List.of(paymentApi, paymentsDb, kafka),
                List.of(connection(paymentApi, paymentsDb, Protocol.DATABASE_READ, ConnectionMode.SYNC,
                                "SELECT payments", null),
                        kafkaConnection(paymentApi, kafka, "settlements.daily", null,
                                new CorrelationMapping("settlementDate", "messageKey"))), null, null, null, null));
        workflows.create(product, new WorkflowRequest(PLACE_ORDER,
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
                                new CorrelationMapping("orderId", "shipmentRef"))), null, null, null, null));
        workflows.create(product, new WorkflowRequest(REFUND_PAYMENT, "Refund a settled payment.",
                new EntryPoint(paymentApi, HttpMethod.POST, "/api/v1/refunds"), false, Set.of("payments"),
                List.of(paymentApi, stripe, paymentsDb, notify),
                List.of(connection(paymentApi, stripe, Protocol.HTTP, ConnectionMode.SYNC, "POST /v1/refunds",
                                new CorrelationMapping("paymentId", "charge")),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "UPDATE payment", null),
                        connection(paymentApi, notify, Protocol.HTTP, ConnectionMode.ASYNC, "POST /notify", null)),
                null, null, null, null));

        createSettlePayment(product, gateway, paymentApi, fraud, paymentsDb, kafka, notify);

        completeConfiguration(product, prod, splunk);
        if (createPayment <= 0) {
            throw new IllegalStateException("The Create Payment workflow was not created");
        }
    }

    /** A workflow with many calls between the same systems: several table writes in one transaction, then a second update. */
    private void createSettlePayment(long product, long gateway, long paymentApi, long fraud, long paymentsDb, long kafka,
                                     long notify) {
        workflows.create(product, new WorkflowRequest("Settle Payment",
                "A settlement that reads a payment, runs a fraud check, writes to several tables in one transaction, "
                        + "publishes an event, and updates the payment again once the notification is confirmed.",
                new EntryPoint(gateway, HttpMethod.POST, "/api/v1/settlements"), false, Set.of("payments", "multi-table"),
                List.of(gateway, paymentApi, fraud, paymentsDb, kafka, notify),
                List.of(connection(gateway, paymentApi, Protocol.HTTP, ConnectionMode.SYNC, "POST /settlements", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_READ, ConnectionMode.SYNC, "SELECT payments",
                                null),
                        connection(paymentApi, fraud, Protocol.HTTP, ConnectionMode.SYNC, "POST /fraud/check",
                                new CorrelationMapping("paymentId", "requestId")),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "INSERT ledger_entries", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "INSERT audit_log", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "INSERT balances", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "INSERT outbox_events", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "INSERT settlements", null),
                        kafkaConnection(paymentApi, kafka, "payments.settled", null,
                                new CorrelationMapping("paymentId", "messageKey")),
                        kafkaConnection(kafka, notify, "payments.settled", "notify-consumer-group",
                                new CorrelationMapping("messageKey", "paymentId")),
                        connection(notify, paymentApi, Protocol.HTTP, ConnectionMode.ASYNC,
                                "PUT /payments/{id}/notified", null),
                        connection(paymentApi, paymentsDb, Protocol.DATABASE_WRITE, ConnectionMode.SYNC,
                                "UPDATE payments", null)), null, null, null, null));
    }

    /**
     * Databases created before a demo workflow existed keep their data, so the missing workflow is added to them
     * (when the systems it needs are still there). Nothing is changed when it already exists.
     */
    private void topUp() {
        Product demo = productRepository.findAll().stream()
                .filter(p -> DEMO_PRODUCT.equalsIgnoreCase(p.getName())).findFirst().orElse(null);
        if (demo == null) {
            return;
        }
        long product = demo.getId();
        boolean present = workflows.listAll(product).stream().anyMatch(w -> "Settle Payment".equalsIgnoreCase(w.name()));
        if (present) {
            return;
        }
        Map<String, Long> byName = new java.util.HashMap<>();
        systems.listAll(product).forEach(x -> byName.put(x.name(), x.id()));
        List<String> needed = List.of("API Gateway", "Payment API", "Fraud Check Lambda", "Payments DB",
                "Kafka Order Events", "Notification Service");
        if (!byName.keySet().containsAll(needed)) {
            LOG.info("Demo workflow 'Settle Payment' not added: some of its systems were renamed or removed");
            return;
        }
        createSettlePayment(product, byName.get("API Gateway"), byName.get("Payment API"), byName.get("Fraud Check Lambda"),
                byName.get("Payments DB"), byName.get("Kafka Order Events"), byName.get("Notification Service"));
        LOG.info("Added demo workflow 'Settle Payment' to the existing demo data");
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
        return workflows.create(product, new WorkflowRequest(CREATE_PAYMENT,
                "Customer payment from the gateway to fraud check, card charge and notification.",
                new EntryPoint(gateway, HttpMethod.POST, "/api/v1/payments"), true, Set.of("payments", "critical"),
                List.of(gateway, paymentApi, fraud, paymentsDb, stripe, kafka, notify), connections, layout,
                List.of(entry(ToolCategory.LOGGING, null, field(null, null, "flow", "create-payment"))),
                List.of(), Map.of("slo", "99.9% of payments in under 2 seconds"))).id();
    }

    private void completeConfiguration(long product, long defaultEnvironment, long defaultTool) {
        products.update(product, new ProductRequest(DEMO_PRODUCT, DEMO_DESCRIPTION, defaultEnvironment, defaultTool,
                InvestigationMode.LINKS_ONLY, List.of(), List.of(), Map.of("contact", "sre@example.com")));
        settings.updateEssential(product, new EssentialSettings(DEMO_PRODUCT,
                List.of("Payments", "Orders", "Platform", "Risk", "Fulfilment", "SRE"), ThemeMode.SYSTEM,
                Map.of("Payments", "payments-team@example.com", "SRE", "sre-oncall@example.com")));
        settings.updateAnalysis(product, new AnalysisSettings(true,
                List.of("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "\\b\\d{13,16}\\b", "\\b\\d{3}-\\d{2}-\\d{4}\\b"),
                Map.of("splunkUrl", "https://splunk.example.com", "requestTimeoutSeconds", "30")));
        settings.updateAdvanced(product, new AdvancedSettings("none", null, null, false, 60, "bezier", "md",
                "horizontal"));
        Product entity = productRepository.findById(product).orElseThrow();
        SetupData data = new SetupData(DEMO_PRODUCT, "links_only",
                List.of(new ToolSelection("Splunk", "splunk", "https://splunk.example.com", null)));
        entity.setSetupState(json.write(new SetupStateDto(6, true, data)));
        entity.setSetupCompleted(true);
        productRepository.save(entity);
    }

    // ---- Logistics Platform -------------------------------------------------------------------------------------

    private void seedSecondProduct() {
        long product = products.create(new ProductRequest(SECOND_PRODUCT,
                "Shipment tracking, a smaller product in the same organization: it shares the production "
                        + "environment and the Datadog tool with Flowark Demo.", null, null, null,
                null, null, null, organizationId)).id();
        long prod = environment(product, "production", "Production", false);
        long datadog = tool(product, "Datadog", ToolCategory.APM, "datadog", null,
                null, urls(prod, "https://app.datadoghq.com"), LinkKind.LOG_SEARCH);
        long aks = platform(product, "Azure AKS cluster", DeploymentModel.CLOUD, CloudProvider.AZURE,
                PlatformType.KUBERNETES,
                List.of(new Location("eastus", "East US", true)), Set.of(prod), List.of(), List.of());
        long sql = platform(product, "Azure SQL managed instance", DeploymentModel.CLOUD, CloudProvider.AZURE,
               
                PlatformType.RELATIONAL_DATABASE, List.of(new Location("eastus", "East US", true)), Set.of(prod), List.of(),
                List.of());
        long shipmentApi = system(product, "Shipment API", aks, "application", datadog, null,
                meta("owner", "Logistics", "language", "Java", "framework", SPRING_BOOT, "identifierField", "shipmentId",
                        "repository", "https://git.example.com/logistics/shipment-api"),
                List.of(dashboard("Shipment API overview", DATADOG_HOST + "shipment-api", datadog, prod,
                        "Track Shipment", null)));
        long trackingDb = system(product, "Tracking DB", sql, "database", datadog, null,
                meta("owner", "Logistics", "databasetype", "PostgreSQL"), List.of());
        workflows.create(product, new WorkflowRequest("Track Shipment", "Look up a shipment's status.",
                new EntryPoint(shipmentApi, HttpMethod.GET, "/api/v1/shipments/{id}"), false, Set.of("logistics"),
                List.of(shipmentApi, trackingDb),
                List.of(connection(shipmentApi, trackingDb, Protocol.DATABASE_READ, ConnectionMode.SYNC,
                        "SELECT shipment", new CorrelationMapping("shipmentId", "id"))), null, null, null, null));
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private long environment(long product, String name, String label, boolean multiRegion) {
        return environments.create(product, new EnvironmentRequest(name, label, multiRegion, null, null)).id();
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

    private long tool(long product, String name, ToolCategory category, String vendor, String template,
                      Map<String, String> variables, List<ToolEnvironmentDto> environmentUrls, LinkKind... links) {
        return tools.create(product, new ToolRequest(name, category, vendor, null, template, variables, null, null,
                environmentUrls, null, links.length == 0 ? null : List.of(links))).id();
    }

    /** A platform shared by the organization and used by the product. */
    private long platform(long product, String name, DeploymentModel model, CloudProvider provider, PlatformType type,
                          List<Location> locations, Set<Long> envs, List<AttributeEntry> attributes,
                          List<Dashboard> dashboards) {
        long id = platforms.createInOrganization(organizationId, new PlatformRequest(name, null, model, provider,
                locations, type, envs, attributes, dashboards, null)).id();
        platforms.use(product, id, null);
        return id;
    }

    /** A platform private to the product (a SaaS service only this product integrates with). */
    private long privatePlatform(long product, String name, DeploymentModel model, CloudProvider provider,
                                 PlatformType type, List<Location> locations, Set<Long> envs,
                                 List<AttributeEntry> attributes, List<Dashboard> dashboards) {
        return platforms.create(product, new PlatformRequest(name, null, model, provider, locations, type, envs,
                attributes, dashboards, null)).id();
    }

    private long system(long product, String name, long platform, String type, Long toolId,
                        List<AttributeField> fields, Map<String, Object> metadata, List<Dashboard> dashboards) {
        List<AttributeEntry> attributes = toolId == null && (fields == null || fields.isEmpty()) ? List.of()
                : List.of(new AttributeEntry(null, toolId, null, fields == null ? List.of() : fields));
        return systems.create(product, new SystemRequest(name, null, platform, type, attributes, dashboards,
                metadata)).id();
    }

    private static AttributeField field(Long environmentId, String region, String name, String value) {
        return new AttributeField(null, environmentId, region, name, value);
    }

    /** Adds the APM entry to a system, with the service name APM tools know it by (role service). */
    private void apmService(long product, long systemId, long apmTool, String service) {
        SystemDto current = systems.get(product, systemId);
        List<AttributeEntry> attributes = new java.util.ArrayList<>(current.attributes());
        attributes.add(new AttributeEntry(null, apmTool, null, List.of(
                new AttributeField(null, null, null, "service", service, AttributeRole.SERVICE))));
        systems.update(product, systemId, new SystemRequest(current.name(), current.description(), current.platformId(),
                current.type(), attributes, current.dashboards(), current.metadata(), current.ownEnvironmentIds(),
                current.excludedToolIds()));
    }

    private static AttributeEntry entry(ToolCategory type, Long toolId, AttributeField... fields) {
        return new AttributeEntry(type, toolId, null, List.of(fields));
    }

    private static Dashboard dashboard(String name, String url, Long toolId, Long environmentId, String workflow,
                                       String description) {
        return new Dashboard(name, url, description, toolId, null, environmentId, null, null, workflow);
    }

    private static Map<String, Object> meta(Object... keysAndValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            out.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return out;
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
