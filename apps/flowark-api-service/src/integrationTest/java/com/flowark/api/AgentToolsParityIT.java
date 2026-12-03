package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.support.RunTokenService;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import com.flowark.model.agent.FlowarkTools.GetQueriesRequest;
import com.flowark.model.agent.FlowarkTools.GetWorkflowRequest;
import com.flowark.model.agent.FlowarkTools.ListScopeRequest;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.enums.Protocol;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.LogHints;
import com.flowark.model.workflow.LogHintsResponse;
import com.flowark.model.workflow.LogIndicator;
import com.flowark.model.workflow.LogOutcome;
import com.flowark.model.workflow.ResponseSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The natural-language Ask must show the same data as the fields form of Investigate. The agent's tools are built on the
 * same {@code InvestigationService}; these tests call both with the same parameters and compare what each returns: the
 * log-search queries and links per system, the aggregated search, the missing list, the dashboards and the workflow.
 */
class AgentToolsParityIT extends AbstractApiIT {

    private static final String TOOLS = "/api/v1/internal/agent-tools/";
    private static final String V = "flowark/v1";
    private static final Instant FROM = Instant.parse("2026-11-05T09:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-05T10:00:00Z");
    private static final String ID = "ord-2026-7f3a";

    @Autowired
    private RunTokenService tokens;

    private long productId;
    private long prod;
    private long splunk;
    private long dynatrace;
    private long datadog;
    private long payment;
    private long paymentsDb;
    private long fraud;
    private long customer;
    private long orphan;
    private long workflowId;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Parity");
        prod = environment(productId, "production", true);
        splunk = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com/");
        dynatrace = tool(productId, "Dynatrace Logs", "dynatrace", prod, "https://abc12345.apps.dynatrace.com");
        datadog = tool(productId, "Datadog", ToolCategory.APM, "datadog", prod, "https://app.datadoghq.com",
                LinkKind.LOG_SEARCH, LinkKind.SERVICE, LinkKind.TRACE, LinkKind.PROBLEMS);
        long aks = createdId("/api/v1/products/" + productId + "/platforms", new PlatformRequest("AKS", null,
                DeploymentModel.CLOUD, CloudProvider.AZURE, List.of(new Location("eastus", null, true),
                new Location("northcentralus", null, false)), PlatformType.KUBERNETES, Set.of(),
                List.of(new AttributeEntry(ToolCategory.LOGGING, null, null, List.of(
                new AttributeField(null, prod, "eastus", "kubernetes.cluster", "aks-east"),
                new AttributeField(null, prod, "northcentralus", "kubernetes.cluster", "aks-ncus")))), null, null));
        payment = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payment API", null, aks,
                "application", List.of(toolEntry(splunk)), List.of(new Dashboard("Payments overview",
                "https://splunk.example.com/en-US/app/search/payments_overview", null, splunk, null, null, null, null,
                null)), Map.of("logIndex", "payments", "identifierField", "orderId")));
        paymentsDb = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Payments DB", null, aks,
                "database", List.of(new AttributeEntry(null, datadog, null, List.of(new AttributeField(null, null, null,
                "service", "payments-db", AttributeRole.SERVICE)))), null,
                null));
        fraud = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Fraud Lambda", null, aks,
                "application", List.of(new AttributeEntry(null, dynatrace, null, List.of())), List.of(new Dashboard(
                "Fraud health", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboard/abc-123",
                null, dynatrace, null, null, null, null, null)), null));
        customer = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Customer API", null, aks,
                "application", null, null, Map.of("boundary", "external")));
        orphan = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Legacy Batch", null, aks,
                "application", null, null, null));
        workflowId = workflowId(productId, workflow("Create Payment", payment,
                List.of(payment, paymentsDb, fraud, customer, orphan), List.of(connection(payment, paymentsDb, true),
                connection(payment, fraud, true), connection(payment, customer, false))));
        token = tokens.issue("run-parity", productId, prod);
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private JsonNode fields(Long workflow, Long system, String identifier, String region, Boolean errorsOnly)
            throws Exception {
        return fields(workflow, system, identifier, region, errorsOnly, null);
    }

    private JsonNode fields(Long workflow, Long system, String identifier, String region, Boolean errorsOnly,
                            AttributeRole role) throws Exception {
        return json(postJson("/api/v1/products/" + productId + "/investigations", new InvestigationRequest(identifier,
                workflow, system, prod, region, null, FROM, TO, role, errorsOnly, null)).andExpect(status().isOk()));
    }

    private JsonNode agent(Long workflow, Long system, String identifier, String region, Boolean errorsOnly)
            throws Exception {
        return agent(workflow, system, identifier, region, errorsOnly, null);
    }

    private JsonNode agent(Long workflow, Long system, String identifier, String region, Boolean errorsOnly,
                           IdentifierRole role) throws Exception {
        return json(tool("get_queries", new GetQueriesRequest(V, "run-parity", identifier, workflow, system, region,
                new Window(FROM, TO), errorsOnly, role)).andExpect(status().isOk()));
    }

    private JsonNode fieldsAnywhere(Long workflow, Long system, String identifier, String region, Boolean errorsOnly)
            throws Exception {
        return json(postJson("/api/v1/products/" + productId + "/investigations", new InvestigationRequest(identifier,
                workflow, system, prod, region, null, FROM, TO, null, errorsOnly, null, true)).andExpect(status().isOk()));
    }

    private JsonNode agentAnywhere(Long workflow, Long system, String identifier, String region, Boolean errorsOnly)
            throws Exception {
        return agent(workflow, system, identifier, region, errorsOnly, IdentifierRole.ANY);
    }

    private ResultActions tool(String name, Object body) throws Exception {
        return send(post(TOOLS + name).header("Authorization", "Bearer " + token), body);
    }

    private static boolean logSearch(JsonNode link) {
        String kind = link.path("kind").asText("log_search");
        return "log_search".equals(kind) && !link.path("query").asText("").isBlank();
    }

    /** (systemId, tool, query, url) of every log-search link of the fields form, in order. */
    private static List<String> fieldsQueries(JsonNode investigation) {
        List<String> out = new ArrayList<>();
        for (JsonNode link : investigation.path("links")) {
            if (logSearch(link)) {
                out.add(link.get("systemId").asLong() + "|" + link.get("toolName").asText() + "|"
                        + link.get("query").asText() + "|" + link.get("url").asText());
            }
        }
        return out;
    }

    /** The same tuples from the agent's tool, in the order the agent receives them. */
    private static List<String> agentQueries(JsonNode queries) {
        List<String> out = new ArrayList<>();
        for (JsonNode system : queries.path("systems")) {
            for (JsonNode q : system.path("queries")) {
                out.add(system.get("systemId").asLong() + "|" + q.get("tool").asText() + "|" + q.get("query").asText()
                        + "|" + q.get("url").asText());
            }
        }
        return out;
    }

    private static List<Long> orderOfSystems(JsonNode investigation) {
        List<Long> out = new ArrayList<>();
        for (JsonNode link : investigation.path("links")) {
            long id = link.get("systemId").asLong();
            if (!out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<Long> orderOfSystemsAgent(JsonNode queries) {
        List<Long> out = new ArrayList<>();
        queries.path("systems").forEach(s -> out.add(s.get("systemId").asLong()));
        return out;
    }

    private static List<String> missingOfFields(JsonNode investigation) {
        List<String> out = new ArrayList<>();
        investigation.path("missingLinks").forEach(m -> out.add(m.path("systemId").asLong() + "|"
                + m.path("systemName").asText() + "|" + m.path("reason").asText()));
        return out;
    }

    private static List<String> missingOfAgent(JsonNode queries) {
        List<String> out = new ArrayList<>();
        queries.path("missing").forEach(m -> out.add(m.path("systemId").asLong() + "|" + m.path("systemName").asText()
                + "|" + m.path("reason").asText()));
        return out;
    }

    private static List<String> dashboardsOfFields(JsonNode investigation) {
        List<String> out = new ArrayList<>();
        investigation.path("dashboards").forEach(d -> out.add(d.get("name").asText() + "|" + d.get("toolName").asText()
                + "|" + d.get("url").asText()));
        return out;
    }

    private static List<String> dashboardsOfAgent(JsonNode queries) {
        List<String> out = new ArrayList<>();
        queries.path("dashboards").forEach(d -> out.add(d.get("name").asText() + "|" + d.get("tool").asText() + "|"
                + d.get("url").asText()));
        return out;
    }

    /** Everything the two answers share, compared at once. */
    private void assertSame(JsonNode fields, JsonNode agent) {
        assertThat(agent.get("mode").asText()).isEqualTo(fields.get("mode").asText());
        assertThat(agent.get("environment").asText()).isEqualTo(fields.get("environmentName").asText());
        assertThat(agent.get("window").get("from").asText()).isEqualTo(fields.get("timeFrom").asText());
        assertThat(agent.get("window").get("to").asText()).isEqualTo(fields.get("timeTo").asText());
        assertThat(agentQueries(agent)).as("log-search queries and links").isEqualTo(fieldsQueries(fields));
        assertThat(orderOfSystemsAgent(agent)).as("systems in order").isEqualTo(orderOfSystems(fields));
        assertThat(missingOfAgent(agent)).as("systems without a link").isEqualTo(missingOfFields(fields));
        assertThat(dashboardsOfAgent(agent)).as("dashboards").isEqualTo(dashboardsOfFields(fields));
        List<String> workflowFields = new ArrayList<>();
        fields.path("workflowLinks").forEach(l -> {
            if (!l.path("query").asText("").isBlank()) {
                workflowFields.add(l.get("toolName").asText() + "|" + l.get("query").asText() + "|"
                        + l.path("url").asText());
            }
        });
        List<String> workflowAgent = new ArrayList<>();
        agent.path("workflowQueries").forEach(q -> workflowAgent.add(q.get("tool").asText() + "|"
                + q.get("query").asText() + "|" + q.path("url").asText()));
        assertThat(workflowAgent).as("workflow-wide queries").isEqualTo(workflowFields);
        if (fields.path("aggregatedLink").isMissingNode()) {
            assertThat(agent.has("aggregated")).isFalse();
        } else {
            assertThat(agent.get("aggregated").get("url").asText()).isEqualTo(fields.get("aggregatedLink").get("url").asText());
            assertThat(agent.get("aggregated").get("tool").asText())
                    .isEqualTo(fields.get("aggregatedLink").get("toolName").asText());
        }
    }

    // ---- the fields form and the agent agree --------------------------------------------------------------------

    @Test
    void shouldAgreeForAnIdentifierInAWorkflow() throws Exception {
        JsonNode fields = fields(workflowId, null, ID, null, null);
        JsonNode agent = agent(workflowId, null, ID, null, null);
        assertThat(fields.get("mode").asText()).isEqualTo("A");
        assertThat(fieldsQueries(fields)).hasSizeGreaterThanOrEqualTo(3);
        assertSame(fields, agent);
        assertThat(agentQueries(agent)).anyMatch(q -> q.contains(ID));
    }

    @Test
    void shouldAgreeForAnIdentifierInOneSystem() throws Exception {
        for (long system : new long[] {payment, paymentsDb, fraud}) {
            JsonNode fields = fields(null, system, ID, null, null);
            JsonNode agent = agent(null, system, ID, null, null);
            assertThat(fields.get("mode").asText()).isEqualTo("A");
            assertSame(fields, agent);
            assertThat(orderOfSystemsAgent(agent)).containsExactly(system);
        }
    }

    @Test
    void shouldAgreeForAnIdentifierOnlyIncludingTheRunnableSearchQuery() throws Exception {
        JsonNode fields = fields(null, null, ID, null, null);
        JsonNode agent = agent(null, null, ID, null, null);
        assertThat(fields.get("mode").asText()).isEqualTo("B");
        assertSame(fields, agent);
        assertThat(fields.get("aggregatedLink").get("query").asText()).as("the fields form's own query text")
                .contains(ID);
        assertThat(agent.get("aggregated").get("query").asText())
                .as("the agent runs the same query text, not the filters text")
                .isEqualTo(fields.get("aggregatedLink").get("query").asText());
    }

    @Test
    void shouldAgreeForAWorkflowOnly() throws Exception {
        JsonNode fields = fields(workflowId, null, null, null, null);
        JsonNode agent = agent(workflowId, null, null, null, null);
        assertThat(fields.get("mode").asText()).isEqualTo("C");
        assertSame(fields, agent);
        assertThat(fields.get("healthRows")).hasSize(5);
        assertThat(agent.get("systems")).as("the same systems carry the same queries without an identifier")
                .isNotEmpty();
    }

    @Test
    void shouldAgreeWhenOnlyErrorsAreRequested() throws Exception {
        JsonNode all = fields(workflowId, null, ID, null, false);
        JsonNode errors = fields(workflowId, null, ID, null, true);
        JsonNode agentErrors = agent(workflowId, null, ID, null, true);
        assertSame(errors, agentErrors);
        assertThat(fieldsQueries(errors)).isNotEqualTo(fieldsQueries(all));
        assertThat(agentQueries(agentErrors)).isNotEqualTo(agentQueries(agent(workflowId, null, ID, null, false)));
    }

    @Test
    void shouldAgreeInAMultiRegionEnvironmentWithAndWithoutARegion() throws Exception {
        JsonNode defaultFields = fields(workflowId, null, ID, null, null);
        JsonNode defaultAgent = agent(workflowId, null, ID, null, null);
        assertSame(defaultFields, defaultAgent);
        assertThat(defaultFields.get("regionUsed").asText()).isEqualTo("eastus");
        JsonNode regionFields = fields(workflowId, null, ID, "northcentralus", null);
        JsonNode regionAgent = agent(workflowId, null, ID, "northcentralus", null);
        assertThat(regionFields.get("regionUsed").asText()).isEqualTo("northcentralus");
        assertSame(regionFields, regionAgent);
        assertThat(agentQueries(regionAgent)).as("the region is in the links")
                .isNotEqualTo(agentQueries(defaultAgent));
    }

    @Test
    void shouldAgreeOnWhichSystemsCannotBeLinked() throws Exception {
        JsonNode fields = fields(workflowId, null, ID, null, null);
        JsonNode agent = agent(workflowId, null, ID, null, null);
        assertThat(missingOfFields(fields)).as("an external system has no link").anyMatch(m -> m.contains("Customer API"));
        assertThat(missingOfAgent(agent)).isEqualTo(missingOfFields(fields));
        assertThat(orderOfSystemsAgent(agent)).doesNotContain(customer);
        assertThat(missingOfAgent(agent)).isNotEmpty();
    }

    @Test
    void shouldGiveTheAgentOnlyLogSearchesOfAToolWithSeveralLinkKindsAndKeepTheOthersInTheFieldsForm() throws Exception {
        JsonNode fields = fields(null, paymentsDb, ID, null, null);
        List<String> kinds = new ArrayList<>();
        fields.get("links").forEach(l -> kinds.add(l.path("kind").asText("log_search")));
        assertThat(kinds).as("the fields form builds every kind").contains("log_search", "service", "trace", "problems");
        JsonNode agent = agent(null, paymentsDb, ID, null, null);
        assertThat(agentQueries(agent)).isEqualTo(fieldsQueries(fields)).hasSize(1);
        assertThat(agent.get("systems").get(0).get("queries").get(0).get("queryId").asText()).contains("log_search");
        assertSame(fields, agent);
    }

    @Test
    void shouldKeepTheQueryIdsUniquePerQuery() throws Exception {
        JsonNode agent = agent(workflowId, null, ID, null, null);
        List<String> ids = new ArrayList<>();
        agent.get("systems").forEach(s -> s.get("queries").forEach(q -> ids.add(q.get("queryId").asText())));
        assertThat(ids).doesNotHaveDuplicates().isNotEmpty();
    }

    @Test
    void shouldAgreeOnDashboardsAndGiveTheAgentTheirMachineReadableReference() throws Exception {
        JsonNode fields = fields(workflowId, null, ID, null, null);
        JsonNode agent = agent(workflowId, null, ID, null, null);
        assertThat(dashboardsOfFields(fields)).hasSizeGreaterThanOrEqualTo(2);
        assertThat(dashboardsOfAgent(agent)).isEqualTo(dashboardsOfFields(fields));
        JsonNode fraudHealth = null;
        for (JsonNode d : agent.get("dashboards")) {
            if ("Fraud health".equals(d.get("name").asText())) {
                fraudHealth = d;
            }
        }
        assertThat(fraudHealth).isNotNull();
        assertThat(fraudHealth.get("ref").asText()).isEqualTo("abc-123");
    }

    @Test
    void shouldGiveTheSameDefaultWindowAndEnvironmentWhenNoWindowIsGiven() throws Exception {
        JsonNode fields = json(postJson("/api/v1/products/" + productId + "/investigations", new InvestigationRequest(ID,
                workflowId, null, prod, null, null, null, null)).andExpect(status().isOk()));
        JsonNode agent = json(tool("get_queries", new GetQueriesRequest(V, "run-parity", ID, workflowId, null, null, null,
                null, null)).andExpect(status().isOk()));
        assertThat(agent.get("environment").asText()).isEqualTo(fields.get("environmentName").asText());
        long fieldsSpan = Instant.parse(fields.get("timeTo").asText()).getEpochSecond()
                - Instant.parse(fields.get("timeFrom").asText()).getEpochSecond();
        long agentSpan = Instant.parse(agent.get("window").get("to").asText()).getEpochSecond()
                - Instant.parse(agent.get("window").get("from").asText()).getEpochSecond();
        assertThat(agentSpan).isEqualTo(fieldsSpan).isEqualTo(3600);
    }

    // ---- the other tools ---------------------------------------------------------------------------------------

    @Test
    void shouldAgreeWithTheWorkflowEndpointOnSystemsEntryPointAndConnections() throws Exception {
        JsonNode workflow = json(mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + workflowId))
                .andExpect(status().isOk()));
        JsonNode tool = json(tool("get_workflow", new GetWorkflowRequest(V, "run-parity", workflowId))
                .andExpect(status().isOk()));
        List<Long> workflowSystems = new ArrayList<>();
        workflow.get("systems").forEach(s -> workflowSystems.add(s.get("systemId").asLong()));
        List<Long> toolSystems = new ArrayList<>();
        tool.get("systems").forEach(s -> toolSystems.add(s.get("id").asLong()));
        assertThat(toolSystems).isEqualTo(workflowSystems);
        assertThat(tool.get("name").asText()).isEqualTo(workflow.get("name").asText());
        assertThat(tool.get("entryPoint").get("systemId").asLong())
                .isEqualTo(workflow.get("entryPoint").get("systemId").asLong());
        assertThat(tool.get("entryPoint").get("endpoint").asText())
                .isEqualTo(workflow.get("entryPoint").get("endpoint").asText());
        assertThat(tool.get("entryPoint").get("method").asText()).isEqualTo(workflow.get("entryPoint").get("method").asText());
        assertThat(tool.get("connections")).hasSameSizeAs(workflow.get("connections"));
        for (int i = 0; i < workflow.get("connections").size(); i++) {
            assertThat(tool.get("connections").get(i).get("fromSystemId").asLong())
                    .isEqualTo(workflow.get("connections").get(i).get("fromSystemId").asLong());
            assertThat(tool.get("connections").get(i).get("toSystemId").asLong())
                    .isEqualTo(workflow.get("connections").get(i).get("toSystemId").asLong());
        }
        for (JsonNode s : tool.get("systems")) {
            assertThat(s.get("boundary").asText()).isEqualTo(s.get("id").asLong() == customer ? "external" : "internal");
        }
    }

    @Test
    void shouldAgreeWithTheListsOfSystemsAndWorkflows() throws Exception {
        JsonNode systems = json(mvc.perform(get("/api/v1/products/" + productId + "/systems").param("size", "200"))
                .andExpect(status().isOk()));
        JsonNode workflows = json(mvc.perform(get("/api/v1/products/" + productId + "/workflows").param("size", "200"))
                .andExpect(status().isOk()));
        JsonNode scope = json(tool("list_scope", new ListScopeRequest(V, "run-parity", null)).andExpect(status().isOk()));
        List<Long> listed = new ArrayList<>();
        systems.get("content").forEach(s -> listed.add(s.get("id").asLong()));
        List<Long> scoped = new ArrayList<>();
        scope.get("systems").forEach(s -> scoped.add(s.get("id").asLong()));
        assertThat(scoped).containsExactlyInAnyOrderElementsOf(listed);
        List<Long> listedFlows = new ArrayList<>();
        workflows.get("content").forEach(w -> listedFlows.add(w.get("id").asLong()));
        List<Long> scopedFlows = new ArrayList<>();
        scope.get("workflows").forEach(w -> scopedFlows.add(w.get("id").asLong()));
        assertThat(scopedFlows).containsExactlyInAnyOrderElementsOf(listedFlows);
        for (JsonNode w : scope.get("workflows")) {
            assertThat(w.get("systemIds")).hasSize(5);
        }
        for (JsonNode s : scope.get("systems")) {
            assertThat(s.get("boundary").asText()).isEqualTo(s.get("id").asLong() == customer ? "external" : "internal");
        }
        assertThat(scope.get("environments")).hasSize(1);
        assertThat(scope.get("environments").get(0).get("id").asLong()).isEqualTo(prod);
    }

    // ---- the identifier kind and the free-text search ------------------------------------------------------------

    @Test
    void shouldMatchForAnObjectIdInAWorkflowAndSearchItAsFreeText() throws Exception {
        JsonNode fields = fields(workflowId, null, ID, null, null, AttributeRole.OBJECT_ID);
        JsonNode agent = agent(workflowId, null, ID, null, null, IdentifierRole.OBJECT_ID);
        assertSame(fields, agent);
        List<String> queries = agentQueries(agent);
        assertThat(queries).isNotEmpty();
        // no system maps an object id field: Splunk and Dynatrace search the id as plain text, never as objectId=...
        assertThat(queries).anySatisfy(q -> assertThat(q).contains("|Splunk|").contains("\"" + ID + "\""));
        assertThat(queries).anySatisfy(q -> assertThat(q).contains("|Dynatrace Logs|")
                .contains("contains(content, \"" + ID + "\")"));
        // Datadog keeps its standard @objectId attribute; the others have none and must not invent one
        assertThat(queries).filteredOn(q -> !q.contains("|Datadog|"))
                .noneSatisfy(q -> assertThat(q).containsIgnoringCase("objectId"));
        List<String> warnings = new ArrayList<>();
        fields.path("links").forEach(l -> {
            if (logSearch(l) && !"Datadog".equals(l.get("toolName").asText())) {
                l.path("warnings").forEach(w -> warnings.add(w.asText()));
            }
        });
        assertThat(warnings).contains("identifier searched as free text");
    }

    @Test
    void shouldMatchForAnObjectIdOnOneSystemAndForIdentifierOnly() throws Exception {
        assertSame(fields(null, payment, ID, null, null, AttributeRole.OBJECT_ID),
                agent(null, payment, ID, null, null, IdentifierRole.OBJECT_ID));
        assertSame(fields(null, null, ID, null, null, AttributeRole.OBJECT_ID),
                agent(null, null, ID, null, null, IdentifierRole.OBJECT_ID));
    }

    @Test
    void shouldKeepTheCorrelationFieldForACorrelationIdGivenExplicitlyOrNot() throws Exception {
        JsonNode defaulted = agent(workflowId, null, ID, null, null);
        JsonNode explicit = agent(workflowId, null, ID, null, null, IdentifierRole.CORRELATION_ID);
        assertSame(fields(workflowId, null, ID, null, null, AttributeRole.CORRELATION_ID), explicit);
        assertThat(agentQueries(explicit)).isEqualTo(agentQueries(defaulted));
        assertThat(agentQueries(explicit)).anySatisfy(q -> assertThat(q).contains("correlationId")
                .doesNotContain("contains(content"));
    }

    @Test
    void shouldMatchForAnObjectIdWithErrorsOnlyAndInARegion() throws Exception {
        assertSame(fields(workflowId, null, ID, "eastus", true, AttributeRole.OBJECT_ID),
                agent(workflowId, null, ID, "eastus", true, IdentifierRole.OBJECT_ID));
    }

    // ---- search anywhere: the identifier in its field or as free text, in one query ---------------------------------------

    @Test
    void shouldMatchForAnyInAWorkflowWithTheCombinedQueryPerVendor() throws Exception {
        JsonNode fields = fieldsAnywhere(workflowId, null, ID, null, null);
        JsonNode agent = agentAnywhere(workflowId, null, ID, null, null);
        assertSame(fields, agent);
        List<String> queries = agentQueries(agent);
        assertThat(queries).anySatisfy(q -> assertThat(q).contains("|Splunk|").contains("(orderId=\"" + ID + "\" OR \"" + ID
                + "\")"));
        assertThat(queries).anySatisfy(q -> assertThat(q).contains("|Dynatrace Logs|")
                .contains("(correlationId == \"" + ID + "\" or contains(content, \"" + ID + "\"))"));
        // the exact field is only ever inside the alternatives, never an unguarded equality
        assertThat(queries).filteredOn(q -> q.contains("|Dynatrace Logs|"))
                .noneSatisfy(q -> assertThat(q).containsPattern("(?<!\\()correlationId == "));
        List<String> warnings = new ArrayList<>();
        fields.path("links").forEach(l -> {
            if (logSearch(l)) {
                l.path("warnings").forEach(w -> warnings.add(w.asText()));
            }
        });
        assertThat(warnings).contains("identifier searched in its field or as free text");
    }

    @Test
    void shouldMatchForAnyOnOneSystemAndForIdentifierOnly() throws Exception {
        assertSame(fieldsAnywhere(null, payment, ID, null, null), agentAnywhere(null, payment, ID, null, null));
        JsonNode fields = fieldsAnywhere(null, null, ID, null, null);
        JsonNode agent = agentAnywhere(null, null, ID, null, null);
        assertSame(fields, agent);
        assertThat(agent.get("mode").asText()).isEqualTo("B");
        assertThat(agent.get("aggregated").get("query").asText()).isEqualTo(fields.get("aggregatedLink").get("query").asText());
    }

    @Test
    void shouldMatchForAnyWithErrorsOnlyAndInARegionAndForAnExternalSystem() throws Exception {
        assertSame(fieldsAnywhere(workflowId, null, ID, "eastus", true), agentAnywhere(workflowId, null, ID, "eastus", true));
        JsonNode agent = agentAnywhere(workflowId, null, ID, null, null);
        assertThat(missingOfAgent(agent)).isEqualTo(missingOfFields(fieldsAnywhere(workflowId, null, ID, null, null)));
        assertThat(missingOfAgent(agent)).isNotEmpty();
    }

    @Test
    void shouldKeepTheAgentsQueriesOfAMultiKindToolUnderAny() throws Exception {
        JsonNode fields = fieldsAnywhere(workflowId, null, ID, null, null);
        JsonNode agent = agentAnywhere(workflowId, null, ID, null, null);
        assertSame(fields, agent);
        // Datadog's log search is the only one of its four link kinds the agent receives
        assertThat(agentQueries(agent)).filteredOn(q -> q.contains("|Datadog|")).allSatisfy(q -> assertThat(q)
                .contains("@correlationId:\"" + ID + "\"").contains("@objectId:\"" + ID + "\"").contains(" OR \"" + ID + "\""));
    }

    @Test
    void shouldChangeNothingForAnyWhenNoIdentifierIsGiven() throws Exception {
        assertSame(fieldsAnywhere(workflowId, null, null, null, null), agentAnywhere(workflowId, null, null, null, null));
    }

    // ---- no identifier: a question about a system or a workflow ---------------------------------------------------------

    @Test
    void shouldMatchForASystemWithNoIdentifierWithAndWithoutErrorsOnly() throws Exception {
        for (Boolean errors : new Boolean[] {null, true}) {
            for (long system : new long[] {payment, fraud}) {
                JsonNode agent = agent(null, system, null, null, errors);
                assertSame(fields(null, system, null, null, errors), agent);
                assertThat(agentQueries(agent)).isNotEmpty().allSatisfy(q -> assertThat(q).doesNotContain("{{"));
            }
        }
        assertThat(agentQueries(agent(null, fraud, null, null, true))).isNotEqualTo(agentQueries(
                agent(null, fraud, null, null, false)));
    }

    @Test
    void shouldMatchForAWorkflowWithNoIdentifierWithErrorsOnlyInARegionAndForAnExternalSystem() throws Exception {
        assertSame(fields(workflowId, null, null, null, true), agent(workflowId, null, null, null, true));
        assertSame(fields(workflowId, null, null, "northcentralus", true),
                agent(workflowId, null, null, "northcentralus", true));
        JsonNode agent = agent(workflowId, null, null, null, true);
        assertThat(missingOfAgent(agent)).isEqualTo(missingOfFields(fields(workflowId, null, null, null, true)))
                .anyMatch(m -> m.contains("Customer API"));
    }

    @Test
    void shouldGiveAValidQueryForEveryDialectWhenNoIdentifierIsGiven() throws Exception {
        JsonNode agent = agent(workflowId, null, null, null, true);
        List<String> queries = agentQueries(agent);
        assertThat(queries).isNotEmpty().allSatisfy(q -> {
            String query = q.split("\\|")[2].trim();
            assertThat(query).isNotBlank().doesNotEndWith("filter").doesNotEndWith("|").doesNotEndWith("AND")
                    .doesNotEndWith("and");
        });
        assertThat(queries).anySatisfy(q -> assertThat(q).contains("|Dynatrace Logs|")
                .doesNotContain("filter |"));
    }

    @Test
    void shouldGiveTheSuccessCodesAndIndicatorsOfTheConnectionsInGetWorkflow() throws Exception {
        long cluster = createdId("/api/v1/products/" + productId + "/platforms", new PlatformRequest("Orders", null,
                DeploymentModel.CLOUD, CloudProvider.AZURE, List.of(new Location("eastus", null, true)),
                PlatformType.KUBERNETES, Set.of(), null, null, null));
        long order = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Order API", null, cluster,
                "application", null, null, null));
        long worker = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Order Worker", null, cluster,
                "application", null, null, null));
        ConnectionRequest call = new ConnectionRequest(order, worker, Protocol.HTTP, null, "POST /api/orders", null,
                new ResponseSpec(List.of(201), List.of(409), null), null, new LogHints(null, new LogHintsResponse(
                new LogOutcome(List.of(200), null, null, List.of(new LogIndicator("message", "Order accepted"),
                new LogIndicator("status", "*"))), null)), null);
        long id = workflowId(productId, workflow("Place Order", order, List.of(order, worker), List.of(call)));
        JsonNode tool = json(tool("get_workflow", new GetWorkflowRequest(V, "run-parity", id)).andExpect(status().isOk()));
        JsonNode connection = tool.get("connections").get(0);
        List<Integer> codes = new ArrayList<>();
        connection.get("successCodes").forEach(c -> codes.add(c.asInt()));
        assertThat(codes).containsExactly(201, 200);
        List<String> indicators = new ArrayList<>();
        connection.get("successIndicators").forEach(i -> indicators.add(i.asText()));
        assertThat(indicators).containsExactly("message=Order accepted", "Order accepted", "status=*");
        JsonNode rest = json(mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + id))
                .andExpect(status().isOk()));
        assertThat(rest.get("connections").get(0).get("response").get("successCodes").get(0).asInt()).isEqualTo(201);
    }

    @Test
    void shouldSearchAShopFlarkLikeSystemWithOnlyAServiceNameByTheDefaultFieldOrTheMessage() throws Exception {
        long aks = createdId("/api/v1/products/" + productId + "/platforms", new PlatformRequest("Cluster", null,
                DeploymentModel.CLOUD, CloudProvider.AZURE, List.of(new Location("eastus", null, true)),
                PlatformType.KUBERNETES, Set.of(), null, null, null));
        long gateway = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Order Gateway", null, aks,
                "application", List.of(new AttributeEntry(null, dynatrace, null, List.of(new AttributeField(null, null, null,
                "service.name", "order-gateway", AttributeRole.SERVICE)))), null, null));
        long mapped = createdId("/api/v1/products/" + productId + "/systems", new SystemRequest("Order Worker", null, aks,
                "application", List.of(new AttributeEntry(null, dynatrace, null, List.of(
                new AttributeField(null, null, null, "service.name", "order-worker", AttributeRole.SERVICE),
                new AttributeField(null, null, null, "correlationId", "{identifier}", AttributeRole.CORRELATION_ID)))),
                null, null));
        String any = "(correlationId == \"ORD-F58611\" or contains(content, \"ORD-F58611\"))";
        JsonNode first = agentAnywhere(null, gateway, "ORD-F58611", null, null);
        assertSame(fieldsAnywhere(null, gateway, "ORD-F58611", null, null), first);
        assertThat(agentQueries(first)).anySatisfy(q -> assertThat(q).contains("fetch logs | filter service.name == "
                + "\"order-gateway\" and " + any));
        JsonNode second = agentAnywhere(null, mapped, "ORD-F58611", null, null);
        assertSame(fieldsAnywhere(null, mapped, "ORD-F58611", null, null), second);
        assertThat(agentQueries(second)).anySatisfy(q -> assertThat(q).contains("service.name == \"order-worker\" and "
                + any));
    }
}
